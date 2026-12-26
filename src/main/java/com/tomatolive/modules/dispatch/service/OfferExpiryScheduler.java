package com.tomatolive.modules.dispatch.service;

import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchOfferRepository;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Periodically expires unaccepted offers past their 30-second deadline using an atomic
 * conditional UPDATE, releases rider capacity, and re-enqueues ORDER_READY via the outbox.
 */
@Component
@ConditionalOnProperty(prefix = "app.dispatch", name = "worker-enabled", havingValue = "true", matchIfMissing = false)
public class OfferExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(OfferExpiryScheduler.class);
    private static final Set<RiderAssignmentStatus> ACTIVE_ASSIGNMENT_STATUSES =
            EnumSet.of(RiderAssignmentStatus.ASSIGNED, RiderAssignmentStatus.PICKED_UP);

    private final DispatchOfferRepository offerRepository;
    private final AssignmentRepository assignmentRepository;
    private final RiderCapacityReservationService capacityReservationService;
    private final DispatchService dispatchService;
    private final DispatchProperties dispatchProperties;
    private final RiderLocationProperties locationProperties;
    private final Clock clock;

    public OfferExpiryScheduler(
            DispatchOfferRepository offerRepository,
            AssignmentRepository assignmentRepository,
            RiderCapacityReservationService capacityReservationService,
            DispatchService dispatchService,
            DispatchProperties dispatchProperties,
            RiderLocationProperties locationProperties,
            Clock clock) {
        this.offerRepository = offerRepository;
        this.assignmentRepository = assignmentRepository;
        this.capacityReservationService = capacityReservationService;
        this.dispatchService = dispatchService;
        this.dispatchProperties = dispatchProperties;
        this.locationProperties = locationProperties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.offer-expiry-scan-ms:2000}")
    @Transactional
    public int expirePendingOffers() {
        Instant now = clock.instant();
        Instant minHeartbeatAt = now.minus(locationProperties.heartbeatTimeout());
        List<UUID> expiredIds = offerRepository.findExpiredPendingOfferIds(
                now, dispatchProperties.offerExpiryBatchSize());

        int expiredCount = 0;
        for (UUID offerId : expiredIds) {
            int updated = offerRepository.markExpiredIfStillPending(offerId, now);
            if (updated == 0) {
                // Lost race to accept/reject or another scheduler instance: never double-release.
                continue;
            }
            expiredCount++;

            DispatchOffer offer = offerRepository.findByIdForUpdate(offerId).orElse(null);
            if (offer == null) {
                continue;
            }

            UUID riderId = offer.getRider().getId();
            UUID orderId = offer.getOrder().getId();
            capacityReservationService.release(riderId, now, minHeartbeatAt);

            if (offer.getOrder().getStatus() == OrderStatus.READY_FOR_PICKUP
                    && !assignmentRepository.existsByOrderIdAndStatusIn(orderId, ACTIVE_ASSIGNMENT_STATUSES)) {
                dispatchService.enqueueOrderReadyOutbox(
                        orderId, offer.getOrder().getRestaurant().getId(), 0, "offer-expiry-" + offerId, now);
            }

            log.info("dispatch_event=OFFER_EXPIRED orderId={} riderId={} offerId={}", orderId, riderId, offerId);
        }
        return expiredCount;
    }
}
