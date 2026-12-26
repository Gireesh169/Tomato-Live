package com.tomatolive.modules.tracking.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.tracking.eta.EtaService;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import com.tomatolive.modules.tracking.model.TrackingEvent;
import com.tomatolive.modules.tracking.model.TrackingEventType;
import com.tomatolive.modules.tracking.pubsub.TrackingEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class OrderTrackingService {

    private final OrderRepository orderRepository;
    private final AssignmentRepository assignmentRepository;
    private final RiderLocationStore locationStore;
    private final EtaService etaService;
    private final OrderTrackingRegistry registry;
    private final TrackingEventPublisher eventPublisher;
    private final Clock clock;

    public OrderTrackingService(
            OrderRepository orderRepository,
            AssignmentRepository assignmentRepository,
            RiderLocationStore locationStore,
            EtaService etaService,
            OrderTrackingRegistry registry,
            TrackingEventPublisher eventPublisher,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.assignmentRepository = assignmentRepository;
        this.locationStore = locationStore;
        this.etaService = etaService;
        this.registry = registry;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    public SseEmitter subscribe(UUID orderId, AuthenticatedUser principal, String lastEventId) {
        Order order = orderRepository.findTrackingViewById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));

        verifyCustomerOwnership(order, principal);

        SseEmitter emitter = registry.register(orderId);

        if (lastEventId != null && !lastEventId.isBlank()) {
            List<TrackingEvent> missed = eventPublisher.getEventsAfter(orderId, lastEventId);
            if (!missed.isEmpty()) {
                for (TrackingEvent event : missed) {
                    registry.sendToEmitter(orderId, emitter, event);
                }
                return emitter;
            }
        }

        sendInitialSnapshot(order, emitter);
        return emitter;
    }

    public void publishStatusChange(UUID orderId, OrderStatus status) {
        TrackingEventType type = switch (status) {
            case DELIVERED -> TrackingEventType.ORDER_DELIVERED;
            case CANCELLED, REJECTED -> TrackingEventType.ORDER_CANCELLED;
            default -> TrackingEventType.ORDER_STATUS_CHANGED;
        };
        eventPublisher.publish(orderId, type, Map.of(
                "orderId", orderId.toString(),
                "status", status.toContractStatus(),
                "internalStatus", status.name()));
        if (status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED || status == OrderStatus.REJECTED) {
            etaService.evictOrder(orderId);
            registry.closeOrder(orderId);
        }
    }

    public void publishRiderAssigned(UUID orderId, UUID riderId, UUID assignmentId, boolean reassigned) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId.toString());
        data.put("riderId", riderId.toString());
        data.put("assignmentId", assignmentId.toString());
        data.put("reassigned", reassigned);
        eventPublisher.publish(orderId, TrackingEventType.RIDER_ASSIGNED, data);
    }

    public void publishRiderLocationAndEta(Order order, UUID riderId, double latitude, double longitude, Instant recordedAt) {
        UUID orderId = order.getId();
        Map<String, Object> locationData = new LinkedHashMap<>();
        locationData.put("orderId", orderId.toString());
        locationData.put("riderId", riderId.toString());
        locationData.put("latitude", latitude);
        locationData.put("longitude", longitude);
        locationData.put("recordedAt", recordedAt.toString());
        eventPublisher.publish(orderId, TrackingEventType.RIDER_LOCATION_UPDATED, locationData);

        EtaEstimate eta = etaService.estimateEta(
                orderId, latitude, longitude, order.getDeliveryLatitude(), order.getDeliveryLongitude());
        eventPublisher.publish(orderId, TrackingEventType.ETA_UPDATED, etaToMap(orderId, eta));
    }

    private void sendInitialSnapshot(Order order, SseEmitter emitter) {
        UUID orderId = order.getId();
        Instant now = clock.instant();

        TrackingEventType statusType = order.getStatus() == OrderStatus.DELIVERED
                ? TrackingEventType.ORDER_DELIVERED
                : TrackingEventType.ORDER_STATUS_CHANGED;
        registry.sendToEmitter(orderId, emitter, new TrackingEvent(
                "snapshot-status-" + now.toEpochMilli(),
                orderId,
                statusType,
                now,
                Map.of("orderId", orderId.toString(), "status", order.getStatus().name())));

        Optional<RiderAssignment> activeAssignment = assignmentRepository.findActiveByOrderId(orderId);
        if (activeAssignment.isEmpty()) {
            return;
        }

        RiderAssignment assignment = activeAssignment.get();
        UUID riderId = assignment.getRider().getId();
        registry.sendToEmitter(orderId, emitter, new TrackingEvent(
                "snapshot-rider-" + now.toEpochMilli(),
                orderId,
                TrackingEventType.RIDER_ASSIGNED,
                now,
                Map.of(
                        "orderId", orderId.toString(),
                        "riderId", riderId.toString(),
                        "assignmentId", assignment.getId().toString())));

        Optional<RiderLocationStore.LiveRiderSnapshot> liveLocation = locationStore.getSnapshot(riderId);
        if (liveLocation.isPresent()) {
            RiderLocationStore.LiveRiderSnapshot loc = liveLocation.get();
            registry.sendToEmitter(orderId, emitter, new TrackingEvent(
                    "snapshot-loc-" + now.toEpochMilli(),
                    orderId,
                    TrackingEventType.RIDER_LOCATION_UPDATED,
                    now,
                    Map.of(
                            "orderId", orderId.toString(),
                            "riderId", riderId.toString(),
                            "latitude", loc.latitude(),
                            "longitude", loc.longitude(),
                            "sequenceNumber", loc.sequenceNumber(),
                            "recordedAt", loc.recordedAt().toString())));

            EtaEstimate eta = etaService.estimateEta(
                    orderId, loc.latitude(), loc.longitude(), order.getDeliveryLatitude(), order.getDeliveryLongitude());
            registry.sendToEmitter(orderId, emitter, new TrackingEvent(
                    "snapshot-eta-" + now.toEpochMilli(),
                    orderId,
                    TrackingEventType.ETA_UPDATED,
                    now,
                    etaToMap(orderId, eta)));
        } else {
            EtaEstimate unavailable = EtaEstimate.unavailable("Rider location not yet available");
            registry.sendToEmitter(orderId, emitter, new TrackingEvent(
                    "snapshot-eta-" + now.toEpochMilli(),
                    orderId,
                    TrackingEventType.ETA_UPDATED,
                    now,
                    etaToMap(orderId, unavailable)));
        }
    }

    private void verifyCustomerOwnership(Order order, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() == UserRole.ADMIN) {
            return;
        }
        if (principal.role() != UserRole.CUSTOMER
                || !order.getCustomer().getUser().getId().equals(principal.id())) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot track another customer's order");
        }
    }

    private Map<String, Object> etaToMap(UUID orderId, EtaEstimate eta) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("orderId", orderId.toString());
        map.put("status", eta.status());
        map.put("estimatedArrivalAt", eta.estimatedArrivalAt() != null ? eta.estimatedArrivalAt().toString() : null);
        map.put("earliestArrivalAt", eta.earliestArrivalAt() != null ? eta.earliestArrivalAt().toString() : null);
        map.put("latestArrivalAt", eta.latestArrivalAt() != null ? eta.latestArrivalAt().toString() : null);
        map.put("durationSeconds", eta.durationSeconds());
        map.put("distanceMeters", eta.distanceMeters());
        map.put("provider", eta.provider());
        map.put("reason", eta.reason());
        return map;
    }
}
