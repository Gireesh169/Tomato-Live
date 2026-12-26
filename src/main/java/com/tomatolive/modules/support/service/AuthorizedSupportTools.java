package com.tomatolive.modules.support.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.support.config.SupportProperties;
import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.tracking.eta.EtaService;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Authorized business-data tools invoked by the Support Orchestrator.
 * Every tool validates caller ownership of {@code orderId} so the AI layer never touches
 * PostgreSQL or Redis directly and never receives another customer's data.
 */
@Component
public class AuthorizedSupportTools {

    private static final Logger log = LoggerFactory.getLogger(AuthorizedSupportTools.class);

    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final AssignmentRepository assignmentRepository;
    private final RiderLocationStore locationStore;
    private final EtaService etaService;
    private final DelayClassifier delayClassifier;
    private final SupportProperties properties;
    private final Clock clock;

    public AuthorizedSupportTools(
            OrderRepository orderRepository,
            OrderEventRepository orderEventRepository,
            AssignmentRepository assignmentRepository,
            RiderLocationStore locationStore,
            EtaService etaService,
            DelayClassifier delayClassifier,
            SupportProperties properties,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.assignmentRepository = assignmentRepository;
        this.locationStore = locationStore;
        this.etaService = etaService;
        this.delayClassifier = delayClassifier;
        this.properties = properties;
        this.clock = clock;
    }

    public Order loadAuthorizedOrder(UUID orderId, AuthenticatedUser principal) {
        if (orderId == null) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR, "orderId must not be null");
        }
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        Order order = orderRepository.findTrackingViewById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));

        if (principal.role() != UserRole.ADMIN
                && (principal.role() != UserRole.CUSTOMER
                || !order.getCustomer().getUser().getId().equals(principal.id()))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You are not authorized to access this order");
        }
        return order;
    }

    public SupportToolSnapshot.OrderStatusData getOrderStatus(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        log.info("support_tool=getOrderStatus orderId={} status={}", orderId, order.getStatus());
        return mapOrderStatus(order);
    }

    public SupportToolSnapshot.RiderLocationData getLatestRiderLocation(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        Optional<RiderAssignment> assignment = assignmentRepository.findActiveByOrderId(order.getId());
        SupportToolSnapshot.RiderLocationData result = resolveRiderLocation(assignment);
        log.info("support_tool=getLatestRiderLocation orderId={} available={} signalLost={}",
                orderId, result.available(), result.signalLost());
        return result;
    }

    public EtaEstimate getCurrentETA(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        Optional<RiderAssignment> assignment = assignmentRepository.findActiveByOrderId(order.getId());
        SupportToolSnapshot.RiderLocationData loc = resolveRiderLocation(assignment);
        EtaEstimate result = resolveEta(order, loc);
        log.info("support_tool=getCurrentETA orderId={} status={}", orderId, result.status());
        return result;
    }

    public List<SupportToolSnapshot.TimelineEntry> getOrderTimeline(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        List<SupportToolSnapshot.TimelineEntry> entries = loadTimeline(order.getId());
        log.info("support_tool=getOrderTimeline orderId={} events={}", orderId, entries.size());
        return entries;
    }

    public SupportToolSnapshot.RestaurantPrepData getRestaurantPreparationStatus(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        SupportToolSnapshot.RestaurantPrepData result = mapRestaurantPrep(order);
        log.info("support_tool=getRestaurantPreparationStatus orderId={} prepExceeded={}",
                orderId, result.prepExceeded());
        return result;
    }

    public DelayClassificationResult getDelayEvidence(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal);
        SupportToolSnapshot.OrderStatusData status = mapOrderStatus(order);
        SupportToolSnapshot.RestaurantPrepData prep = mapRestaurantPrep(order);
        Optional<RiderAssignment> assignment = assignmentRepository.findActiveByOrderId(order.getId());
        SupportToolSnapshot.RiderLocationData loc = resolveRiderLocation(assignment);
        EtaEstimate eta = resolveEta(order, loc);
        DelayClassificationResult result = delayClassifier.classify(status, prep, assignment, loc, eta);
        log.info("support_tool=getDelayEvidence orderId={} cause={} confidence={}",
                orderId, result.cause(), result.confidence());
        return result;
    }

    SupportToolSnapshot.OrderStatusData mapOrderStatus(Order order) {
        return new SupportToolSnapshot.OrderStatusData(
                order.getId(),
                order.getOrderNumber(),
                order.getStatus().name(),
                order.getPlacedAt(),
                order.getConfirmedAt(),
                order.getReadyAt(),
                order.getDeliveredAt(),
                order.getCancelledAt());
    }

    SupportToolSnapshot.RiderLocationData resolveRiderLocation(Optional<RiderAssignment> assignment) {
        if (assignment.isEmpty()) {
            return new SupportToolSnapshot.RiderLocationData(
                    false, null, null, null, null, null, false, "No active rider assigned");
        }
        UUID riderId = assignment.get().getRider().getId();
        Optional<RiderLocationStore.LiveRiderSnapshot> snap = locationStore.getSnapshot(riderId);
        if (snap.isEmpty()) {
            return new SupportToolSnapshot.RiderLocationData(
                    false, riderId, null, null, null, null, true, "No live rider location available");
        }
        RiderLocationStore.LiveRiderSnapshot loc = snap.get();
        long ageSeconds = Math.max(0L, Duration.between(loc.recordedAt(), clock.instant()).toSeconds());
        boolean signalLost = ageSeconds > properties.locationStaleSeconds();
        return new SupportToolSnapshot.RiderLocationData(
                true, riderId, loc.latitude(), loc.longitude(), loc.recordedAt(), ageSeconds, signalLost,
                signalLost ? "Rider location heartbeat is stale" : null);
    }

    EtaEstimate resolveEta(Order order, SupportToolSnapshot.RiderLocationData loc) {
        if (!loc.available() || loc.latitude() == null || loc.longitude() == null) {
            return EtaEstimate.unavailable("Rider location is unavailable");
        }
        return etaService.estimateEta(
                order.getId(),
                loc.latitude(),
                loc.longitude(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude());
    }

    List<SupportToolSnapshot.TimelineEntry> loadTimeline(UUID orderId) {
        return orderEventRepository.findByOrderIdOrderByOccurredAtAsc(orderId).stream()
                .map(e -> new SupportToolSnapshot.TimelineEntry(
                        e.getEventType(), e.getFromStatus(), e.getToStatus(), e.getOccurredAt(), e.getReason()))
                .toList();
    }

    SupportToolSnapshot.RestaurantPrepData mapRestaurantPrep(Order order) {
        int expected = order.getRestaurant().getPrepTimeMinutes();
        Instant confirmedAt = order.getConfirmedAt();
        Instant readyAt = order.getReadyAt();
        Long elapsed = null;
        boolean exceeded = false;
        if (confirmedAt != null) {
            Instant end = readyAt != null ? readyAt : clock.instant();
            elapsed = Math.max(0L, Duration.between(confirmedAt, end).toMinutes());
            exceeded = elapsed > expected;
        }
        return new SupportToolSnapshot.RestaurantPrepData(
                order.getRestaurant().getId(),
                order.getRestaurant().getName(),
                expected,
                confirmedAt,
                readyAt,
                elapsed,
                exceeded);
    }
}
