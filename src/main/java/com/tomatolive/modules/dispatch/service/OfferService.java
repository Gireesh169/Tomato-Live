package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.api.dto.OfferAcceptResponse;
import com.tomatolive.modules.dispatch.api.dto.OfferResponse;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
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
import com.tomatolive.modules.rider.repository.RiderRepository;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class OfferService {

    private static final Logger log = LoggerFactory.getLogger(OfferService.class);
    private static final Set<RiderAssignmentStatus> ACTIVE_ASSIGNMENT_STATUSES =
            EnumSet.of(RiderAssignmentStatus.ASSIGNED, RiderAssignmentStatus.PICKED_UP);

    private final DispatchOfferRepository offerRepository;
    private final AssignmentRepository assignmentRepository;
    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final RiderRepository riderRepository;
    private final RiderCapacityReservationService capacityReservationService;
    private final DispatchService dispatchService;
    private final RiderLocationProperties locationProperties;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public OfferService(
            DispatchOfferRepository offerRepository,
            AssignmentRepository assignmentRepository,
            OrderRepository orderRepository,
            OrderEventRepository orderEventRepository,
            OutboxEventRepository outboxEventRepository,
            RiderRepository riderRepository,
            RiderCapacityReservationService capacityReservationService,
            DispatchService dispatchService,
            RiderLocationProperties locationProperties,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.offerRepository = offerRepository;
        this.assignmentRepository = assignmentRepository;
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.riderRepository = riderRepository;
        this.capacityReservationService = capacityReservationService;
        this.dispatchService = dispatchService;
        this.locationProperties = locationProperties;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<OfferResponse> getRiderOffers(UUID riderId, AuthenticatedUser principal, boolean includeHistory) {
        verifyRiderAccess(riderId, principal);
        List<DispatchOffer> offers = includeHistory
                ? offerRepository.findAllOffersForRider(riderId)
                : offerRepository.findActivePendingOffersForRider(riderId, clock.instant());
        if (!offers.isEmpty()) {
            log.info("dispatch_event=OFFER_FETCHED_BY_RIDER riderId={} offerCount={} includeHistory={}",
                    riderId, offers.size(), includeHistory);
        } else {
            log.debug("dispatch_event=OFFER_FETCHED_BY_RIDER riderId={} offerCount=0 includeHistory={}",
                    riderId, includeHistory);
        }
        return offers.stream().map(OfferResponse::from).toList();
    }

    @Transactional(noRollbackFor = ExpiredOfferCommitException.class)
    public OfferAcceptResponse acceptOffer(UUID riderId, UUID offerId, AuthenticatedUser principal, String traceId) {
        verifyRiderAccess(riderId, principal);
        Instant now = clock.instant();

        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.OFFER_NOT_FOUND,
                        "Dispatch offer not found"));

        if (!offer.getRider().getId().equals(riderId)) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot accept another rider's delivery offer");
        }

        // Idempotent duplicate acceptance request.
        if (offer.getStatus() == DispatchOfferStatus.ACCEPTED) {
            RiderAssignment existing = assignmentRepository.findByDispatchOfferId(offer.getId())
                    .orElseThrow(() -> new AppException(HttpStatus.CONFLICT, ApiErrorCode.OFFER_NOT_PENDING,
                            "Offer already accepted"));
            return new OfferAcceptResponse(
                    offer.getId(),
                    offer.getOrder().getId(),
                    riderId,
                    existing.getId(),
                    offer.getStatus(),
                    existing.getStatus(),
                    existing.getAssignedAt(),
                    true);
        }

        // Expired offer can NEVER be accepted; persist expiry + release reservation atomically.
        if (offer.getStatus() == DispatchOfferStatus.PENDING && offer.isExpiredAt(now)) {
            offer.markExpired(now);
            offerRepository.saveAndFlush(offer);
            capacityReservationService.release(riderId, now, now.minus(locationProperties.heartbeatTimeout()));
            dispatchService.enqueueOrderReadyOutbox(
                    offer.getOrder().getId(), offer.getOrder().getRestaurant().getId(), 0, traceId, now);
            throw new ExpiredOfferCommitException("Offer has expired and cannot be accepted");
        }

        if (offer.getStatus() != DispatchOfferStatus.PENDING) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.OFFER_NOT_PENDING,
                    "Offer is no longer pending (status=" + offer.getStatus() + ")");
        }

        Order order = orderRepository.findByIdForUpdate(offer.getOrder().getId())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));

        if (order.getStatus() != OrderStatus.READY_FOR_PICKUP) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.ORDER_NOT_READY,
                    "Order is not ready for assignment (status=" + order.getStatus() + ")");
        }

        if (assignmentRepository.existsByOrderIdAndStatusIn(order.getId(), ACTIVE_ASSIGNMENT_STATUSES)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.ORDER_ALREADY_ASSIGNED,
                    "Order already has an active rider assignment");
        }

        offer.markAccepted(now);
        RiderAssignment assignment = assignmentRepository.saveAndFlush(
                RiderAssignment.assigned(order, offer.getRider(), offer, now));

        orderEventRepository.save(OrderEvent.systemEvent(
                order,
                "RIDER_ASSIGNED",
                order.getStatus().name(),
                order.getStatus().name(),
                "Rider accepted dispatch offer",
                toJson(Map.of(
                        "offerId", offer.getId().toString(),
                        "assignmentId", assignment.getId().toString(),
                        "riderId", riderId.toString())),
                traceId,
                now));

        outboxEventRepository.save(OutboxEvent.pending(
                "ORDER",
                order.getId(),
                "rider.assigned",
                toJson(Map.of(
                        "orderId", order.getId().toString(),
                        "assignmentId", assignment.getId().toString(),
                        "riderId", riderId.toString(),
                        "offerId", offer.getId().toString(),
                        "assignedAt", now.toString())),
                toJson(Map.of("traceId", traceId != null ? traceId : "")),
                now));

        log.info("dispatch_event=OFFER_ACCEPTED orderId={} riderId={} offerId={} assignmentId={} traceId={}",
                order.getId(), riderId, offer.getId(), assignment.getId(), traceId);

        UUID customerUserId = order.getCustomer() != null && order.getCustomer().getUser() != null
                ? order.getCustomer().getUser().getId() : null;
        eventPublisher.publishEvent(new TrackingDomainEvents.RiderAssignedEvent(
                order.getId(), customerUserId, riderId, assignment.getId(), false));

        return new OfferAcceptResponse(
                offer.getId(),
                order.getId(),
                riderId,
                assignment.getId(),
                offer.getStatus(),
                assignment.getStatus(),
                assignment.getAssignedAt(),
                false);
    }

    @Transactional
    public OfferResponse rejectOffer(UUID riderId, UUID offerId, AuthenticatedUser principal, String traceId) {
        verifyRiderAccess(riderId, principal);
        Instant now = clock.instant();

        DispatchOffer offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.OFFER_NOT_FOUND,
                        "Dispatch offer not found"));

        if (!offer.getRider().getId().equals(riderId)) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot reject another rider's delivery offer");
        }

        if (offer.getStatus() == DispatchOfferStatus.REJECTED) {
            return OfferResponse.from(offer);
        }
        if (offer.getStatus() != DispatchOfferStatus.PENDING) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.OFFER_NOT_PENDING,
                    "Offer is no longer pending (status=" + offer.getStatus() + ")");
        }

        offer.markRejected(now);
        offerRepository.saveAndFlush(offer);
        capacityReservationService.release(riderId, now, now.minus(locationProperties.heartbeatTimeout()));

        Order order = offer.getOrder();
        if (order.getStatus() == OrderStatus.READY_FOR_PICKUP
                && !assignmentRepository.existsByOrderIdAndStatusIn(order.getId(), ACTIVE_ASSIGNMENT_STATUSES)) {
            dispatchService.enqueueOrderReadyOutbox(
                    order.getId(), order.getRestaurant().getId(), 0, traceId, now);
        }

        log.info("dispatch_event=OFFER_REJECTED orderId={} riderId={} offerId={} traceId={}",
                order.getId(), riderId, offer.getId(), traceId);
        return OfferResponse.from(offer);
    }

    private void verifyRiderAccess(UUID riderId, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() == UserRole.ADMIN) {
            return;
        }
        if (principal.role() != UserRole.RIDER) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Only the owning rider may access these offers");
        }
        UUID ownerUserId = riderRepository.findOwnerUserIdByRiderId(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));
        if (!principal.id().equals(ownerUserId)) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot access another rider's delivery offers");
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize offer event payload", ex);
        }
    }

    static class ExpiredOfferCommitException extends AppException {
        ExpiredOfferCommitException(String message) {
            super(HttpStatus.CONFLICT, ApiErrorCode.OFFER_EXPIRED, message);
        }
    }
}
