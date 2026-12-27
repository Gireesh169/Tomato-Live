package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchOfferRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.location.NearbyRider;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);
    private static final Set<RiderAssignmentStatus> ACTIVE_ASSIGNMENT_STATUSES =
            EnumSet.of(RiderAssignmentStatus.ASSIGNED, RiderAssignmentStatus.PICKED_UP);

    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final AssignmentRepository assignmentRepository;
    private final DispatchOfferRepository offerRepository;
    private final RiderRepository riderRepository;
    private final RiderLocationStore locationStore;
    private final RiderEligibilityService eligibilityService;
    private final RiderCapacityReservationService capacityReservationService;
    private final RiderNotificationPort notificationPort;
    private final DispatchProperties dispatchProperties;
    private final RiderLocationProperties locationProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public DispatchService(
            OrderRepository orderRepository,
            OrderEventRepository orderEventRepository,
            OutboxEventRepository outboxEventRepository,
            AssignmentRepository assignmentRepository,
            DispatchOfferRepository offerRepository,
            RiderRepository riderRepository,
            RiderLocationStore locationStore,
            RiderEligibilityService eligibilityService,
            RiderCapacityReservationService capacityReservationService,
            RiderNotificationPort notificationPort,
            DispatchProperties dispatchProperties,
            RiderLocationProperties locationProperties,
            ObjectMapper objectMapper,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.assignmentRepository = assignmentRepository;
        this.offerRepository = offerRepository;
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.eligibilityService = eligibilityService;
        this.capacityReservationService = capacityReservationService;
        this.notificationPort = notificationPort;
        this.dispatchProperties = dispatchProperties;
        this.locationProperties = locationProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Marks an order READY_FOR_PICKUP and persists ORDER_READY + outbox event atomically.
     * Never performs rider selection or dispatch synchronously inside the order HTTP request.
     */
    @Transactional
    public void markOrderReadyAndEnqueue(UUID orderId, String traceId) {
        Instant now = clock.instant();
        Order order = orderRepository.findByIdWithRestaurantForUpdate(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));

        OrderStatus previous = order.getStatus();
        boolean changed = order.markReadyForPickup(now);
        if (!changed) {
            log.info("dispatch_event=ORDER_ALREADY_READY orderId={} traceId={}", orderId, traceId);
            return;
        }

        orderEventRepository.save(OrderEvent.systemEvent(
                order,
                "ORDER_READY",
                previous.name(),
                order.getStatus().name(),
                "Order ready for pickup; queued for asynchronous dispatch",
                toJson(Map.of("orderId", orderId.toString(), "restaurantId", order.getRestaurant().getId().toString())),
                traceId,
                now));

        enqueueOrderReadyOutbox(order.getId(), order.getRestaurant().getId(), 0, traceId, now);
        log.info("dispatch_event=ORDER_READY_ENQUEUED orderId={} restaurantId={} traceId={}",
                orderId, order.getRestaurant().getId(), traceId);
    }

    @Transactional
    public boolean retryDispatchIfEligible(UUID orderId, String traceId) {
        Instant now = clock.instant();
        Order order = orderRepository.findByIdWithRestaurantForUpdate(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));

        if (order.getStatus() != OrderStatus.READY_FOR_PICKUP) {
            log.info("dispatch_event=RETRY_SKIPPED_NON_READY orderId={} status={} traceId={}",
                    orderId, order.getStatus(), traceId);
            return false;
        }
        if (assignmentRepository.existsByOrderIdAndStatusIn(orderId, ACTIVE_ASSIGNMENT_STATUSES)) {
            log.info("dispatch_event=RETRY_SKIPPED_ALREADY_ASSIGNED orderId={} traceId={}", orderId, traceId);
            return false;
        }
        if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                orderId, DispatchOfferStatus.PENDING, now)) {
            log.info("dispatch_event=RETRY_SKIPPED_PENDING_OFFER_EXISTS orderId={} traceId={}", orderId, traceId);
            return false;
        }

        enqueueOrderReadyOutbox(order.getId(), order.getRestaurant().getId(), 0, traceId, now);
        log.info("dispatch_event=ORDER_READY_ENQUEUED orderId={} restaurantId={} retry=true traceId={}",
                orderId, order.getRestaurant().getId(), traceId);
        return true;
    }

    /**
     * Asynchronous dispatch worker entrypoint. PostgreSQL locks + unique indexes are the final source of truth;
     * duplicate queue deliveries and stale workers are strictly idempotent.
     */
    @Transactional
    public Optional<DispatchOffer> processOrderReadyEvent(OrderReadyEvent event) {
        Instant now = clock.instant();
        log.info("dispatch_event=DISPATCH_STARTED orderId={} restaurantId={} attempt={} traceId={}",
                event.orderId(), event.restaurantId(), event.attempt(), event.traceId());

        Order order = orderRepository.findByIdWithRestaurantForUpdate(event.orderId()).orElse(null);
        if (order == null) {
            log.warn("dispatch_event=DISPATCH_FAILED orderId={} failureReason=ORDER_MISSING attempt={} traceId={}",
                    event.orderId(), event.attempt(), event.traceId());
            return Optional.empty();
        }

        if (order.getStatus() != OrderStatus.READY_FOR_PICKUP) {
            log.info("dispatch_event=SKIP_NON_READY_ORDER orderId={} status={} traceId={}",
                    order.getId(), order.getStatus(), event.traceId());
            return Optional.empty();
        }

        if (assignmentRepository.existsByOrderIdAndStatusIn(order.getId(), ACTIVE_ASSIGNMENT_STATUSES)) {
            log.info("dispatch_event=SKIP_ALREADY_ASSIGNED orderId={} traceId={}", order.getId(), event.traceId());
            return Optional.empty();
        }

        if (offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                order.getId(), DispatchOfferStatus.PENDING, now)) {
            log.info("dispatch_event=SKIP_PENDING_OFFER_EXISTS orderId={} traceId={}", order.getId(), event.traceId());
            return Optional.empty();
        }

        double pickupLat = order.getRestaurant().getLatitude();
        double pickupLon = order.getRestaurant().getLongitude();
        Instant minHeartbeatAt = now.minus(locationProperties.heartbeatTimeout());

        List<NearbyRider> geoCandidates = locationStore.findNearbyOnlineRiders(
                pickupLat,
                pickupLon,
                dispatchProperties.searchRadiusMeters(),
                dispatchProperties.maxCandidates(),
                minHeartbeatAt);
        log.info("dispatch_event=REDIS_GEO_CANDIDATES_FOUND orderId={} candidateCount={} radiusMeters={} minHeartbeatAt={} attempt={} traceId={}",
                order.getId(), geoCandidates.size(), dispatchProperties.searchRadiusMeters(), minHeartbeatAt,
                event.attempt(), event.traceId());

        Set<UUID> exhaustedRiders = new HashSet<>(offerRepository.findExhaustedRiderIdsByOrderId(order.getId()));
        List<RiderEligibilityService.EligibleRiderCandidate> eligible =
                eligibilityService.filterAndScore(geoCandidates, exhaustedRiders, minHeartbeatAt);
        log.info("dispatch_event=RIDER_ELIGIBILITY_CHECKED orderId={} candidateCount={} exhaustedCount={} eligibleCount={} attempt={} traceId={}",
                order.getId(), geoCandidates.size(), exhaustedRiders.size(), eligible.size(),
                event.attempt(), event.traceId());

        int contentionCount = 0;
        for (RiderEligibilityService.EligibleRiderCandidate candidate : eligible) {
            if (!capacityReservationService.tryReserve(candidate.riderId(), now, minHeartbeatAt)) {
                contentionCount++;
                log.debug("dispatch_event=CAPACITY_CONTENTION orderId={} riderId={} traceId={}",
                        order.getId(), candidate.riderId(), event.traceId());
                continue;
            }
            log.info("dispatch_event=RIDER_CAPACITY_RESERVED orderId={} riderId={} distanceMeters={} score={} traceId={}",
                    order.getId(), candidate.riderId(), Math.round(Math.max(0.0, candidate.distanceMeters())),
                    String.format("%.3f", candidate.dispatchScore()), event.traceId());

            Rider rider = riderRepository.getReferenceById(candidate.riderId());
            Instant expiresAt = now.plus(dispatchProperties.offerTtl());
            int distanceMeters = (int) Math.round(Math.max(0.0, candidate.distanceMeters()));

            DispatchOffer offer = offerRepository.saveAndFlush(DispatchOffer.pending(
                    order,
                    rider,
                    distanceMeters,
                    order.getDeliveryFeeAmount(),
                    order.getCurrency(),
                    now,
                    expiresAt));

            orderEventRepository.save(OrderEvent.systemEvent(
                    order,
                    "DISPATCH_OFFER_CREATED",
                    order.getStatus().name(),
                    order.getStatus().name(),
                    "Offer sent to eligible rider",
                    toJson(Map.of(
                            "offerId", offer.getId().toString(),
                            "riderId", candidate.riderId().toString(),
                            "distanceMeters", distanceMeters,
                            "dispatchScore", candidate.dispatchScore(),
                            "expiresAt", expiresAt.toString())),
                    event.traceId(),
                    now));

            log.info("dispatch_event=OFFER_CREATED orderId={} riderId={} offerId={} distanceMeters={} score={} expiresAt={} attempt={} traceId={}",
                    order.getId(), candidate.riderId(), offer.getId(), distanceMeters,
                    String.format("%.3f", candidate.dispatchScore()), expiresAt, event.attempt(), event.traceId());

            notificationPort.notifyOfferCreated(
                    candidate.riderId(),
                    order.getId(),
                    offer.getId(),
                    distanceMeters,
                    offer.getEstimatedPayoutAmount(),
                    offer.getCurrency(),
                    expiresAt,
                    event.traceId());
            log.info("dispatch_event=OFFER_NOTIFICATION_SENT orderId={} riderId={} offerId={} traceId={}",
                    order.getId(), candidate.riderId(), offer.getId(), event.traceId());

            return Optional.of(offer);
        }

        String failureReason;
        if (geoCandidates.isEmpty()) {
            failureReason = "NO_REDIS_GEO_CANDIDATES";
        } else if (eligible.isEmpty()) {
            boolean allExhausted = geoCandidates.stream().allMatch(c -> exhaustedRiders.contains(c.riderId()));
            failureReason = allExhausted ? "ALL_CANDIDATES_EXHAUSTED" : "NO_POSTGRES_ELIGIBLE_RIDERS";
        } else if (contentionCount > 0) {
            failureReason = "CAPACITY_CONTENTION";
        } else {
            failureReason = "UNKNOWN";
        }

        log.warn("dispatch_event=NO_ELIGIBLE_RIDER orderId={} candidateCount={} eligibleCount={} exhaustedCount={} contentionCount={} failureReason={} attempt={} traceId={}",
                order.getId(), geoCandidates.size(), eligible.size(), exhaustedRiders.size(),
                contentionCount, failureReason, event.attempt(), event.traceId());
        throw new NoEligibleRiderException(
                "No eligible rider available for order " + order.getId() + " (" + failureReason + ")");
    }

    public void enqueueOrderReadyOutbox(UUID orderId, UUID restaurantId, int attempt, String traceId, Instant now) {
        OrderReadyEvent event = new OrderReadyEvent(orderId, restaurantId, attempt, now, traceId);
        outboxEventRepository.save(OutboxEvent.pending(
                "ORDER",
                orderId,
                DispatchOutboxPublisher.EVENT_ORDER_READY,
                toJson(event),
                toJson(Map.of("traceId", traceId != null ? traceId : "")),
                now));
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize dispatch event payload", ex);
        }
    }
}
