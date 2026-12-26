package com.tomatolive.modules.dispatch.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.dispatch.config.BatchingProperties;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.domain.DispatchBatch;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchBatchRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.tracking.eta.RouteResult;
import com.tomatolive.modules.tracking.eta.RoutingProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Smart two-order batching service. Strictly permits batching ONLY when:
 *  - Rider has capacity for BOTH orders simultaneously (atomic 2-slot DB reservation)
 *  - Pickup locations are within configured separation threshold
 *  - Real routing provider confirms detour ratio and total delivery window are acceptable
 *  - Rider accepts the complete batch atomically (both assignments created together)
 */
@Service
public class OrderBatchingService {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;
    private static final Set<RiderAssignmentStatus> ACTIVE_STATUSES =
            EnumSet.of(RiderAssignmentStatus.ASSIGNED, RiderAssignmentStatus.PICKED_UP);

    private final BatchingProperties batchingProperties;
    private final DispatchProperties dispatchProperties;
    private final RiderLocationProperties locationProperties;
    private final RoutingProvider routingProvider;
    private final RiderCapacityReservationService capacityService;
    private final DispatchBatchRepository batchRepository;
    private final AssignmentRepository assignmentRepository;
    private final Clock clock;

    public OrderBatchingService(
            BatchingProperties batchingProperties,
            DispatchProperties dispatchProperties,
            RiderLocationProperties locationProperties,
            RoutingProvider routingProvider,
            RiderCapacityReservationService capacityService,
            DispatchBatchRepository batchRepository,
            AssignmentRepository assignmentRepository,
            Clock clock) {
        this.batchingProperties = batchingProperties;
        this.dispatchProperties = dispatchProperties;
        this.locationProperties = locationProperties;
        this.routingProvider = routingProvider;
        this.capacityService = capacityService;
        this.batchRepository = batchRepository;
        this.assignmentRepository = assignmentRepository;
        this.clock = clock;
    }

    @Transactional
    public Optional<DispatchBatch> tryCreateBatch(Rider rider, Order primary, Order secondary) {
        if (primary.getId().equals(secondary.getId())) {
            return Optional.empty();
        }
        double p1Lat = primary.getRestaurant().getLatitude();
        double p1Lon = primary.getRestaurant().getLongitude();
        double p2Lat = secondary.getRestaurant().getLatitude();
        double p2Lon = secondary.getRestaurant().getLongitude();
        double d1Lat = primary.getDeliveryLatitude();
        double d1Lon = primary.getDeliveryLongitude();
        double d2Lat = secondary.getDeliveryLatitude();
        double d2Lon = secondary.getDeliveryLongitude();

        double pickupSep = haversineMeters(p1Lat, p1Lon, p2Lat, p2Lon);
        if (pickupSep > batchingProperties.maxPickupSeparationMeters()) {
            return Optional.empty();
        }

        // Must use real routing provider — refuse batching if route data is unavailable.
        Optional<RouteResult> leg1 = routingProvider.computeRoute(p1Lat, p1Lon, d1Lat, d1Lon);
        Optional<RouteResult> leg2 = routingProvider.computeRoute(p2Lat, p2Lon, d2Lat, d2Lon);
        Optional<RouteResult> dropHop = routingProvider.computeRoute(d1Lat, d1Lon, d2Lat, d2Lon);
        if (leg1.isEmpty() || leg2.isEmpty() || dropHop.isEmpty()) {
            return Optional.empty();
        }

        double baselineDistance = Math.max(1.0, leg1.get().distanceMeters() + leg2.get().distanceMeters());
        double combinedDistance = pickupSep + leg1.get().distanceMeters() + dropHop.get().distanceMeters();
        double detourRatio = Math.max(1.0, combinedDistance / baselineDistance);
        if (detourRatio > batchingProperties.maxDetourRatio()) {
            return Optional.empty();
        }

        int totalWindowMinutes = (int) Math.ceil((leg1.get().durationSeconds() + dropHop.get().durationSeconds()) / 60.0);
        if (totalWindowMinutes > batchingProperties.maxWindowMinutes()) {
            return Optional.empty();
        }

        Instant now = clock.instant();
        Instant minHeartbeat = now.minus(locationProperties.heartbeatTimeout());
        if (!capacityService.tryReserveBatch(rider.getId(), 2, now, minHeartbeat)) {
            return Optional.empty();
        }

        DispatchBatch batch = DispatchBatch.pending(
                rider,
                primary,
                secondary,
                pickupSep,
                Math.round(detourRatio * 1000.0) / 1000.0,
                Math.max(1, totalWindowMinutes),
                now.plus(dispatchProperties.offerTtl()),
                now);
        return Optional.of(batchRepository.saveAndFlush(batch));
    }

    @Transactional
    public List<RiderAssignment> acceptBatch(UUID riderId, UUID batchId) {
        Instant now = clock.instant();
        DispatchBatch batch = batchRepository.findByIdForUpdate(batchId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.OFFER_NOT_FOUND,
                        "Dispatch batch not found"));

        if (!batch.getRider().getId().equals(riderId)) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot accept another rider's batch");
        }
        if (!"PENDING".equals(batch.getStatus())) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.OFFER_NOT_PENDING,
                    "Batch is no longer pending");
        }
        if (!batch.getExpiresAt().isAfter(now)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.OFFER_EXPIRED,
                    "Batch offer has expired");
        }

        if (assignmentRepository.existsByOrderIdAndStatusIn(batch.getPrimaryOrder().getId(), ACTIVE_STATUSES)
                || assignmentRepository.existsByOrderIdAndStatusIn(batch.getSecondaryOrder().getId(), ACTIVE_STATUSES)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.ORDER_ALREADY_ASSIGNED,
                    "One or both orders in batch already have active assignments");
        }

        batch.markAccepted(now);
        RiderAssignment a1 = assignmentRepository.saveAndFlush(
                RiderAssignment.assigned(batch.getPrimaryOrder(), batch.getRider(), null, now));
        RiderAssignment a2 = assignmentRepository.saveAndFlush(
                RiderAssignment.assigned(batch.getSecondaryOrder(), batch.getRider(), null, now));
        return List.of(a1, a2);
    }

    private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
