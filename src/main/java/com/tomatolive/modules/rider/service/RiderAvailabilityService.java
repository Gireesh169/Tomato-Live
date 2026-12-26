package com.tomatolive.modules.rider.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.rider.api.dto.RiderAvailabilityRequest;
import com.tomatolive.modules.rider.api.dto.RiderAvailabilityResponse;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.domain.RiderAvailability;
import com.tomatolive.modules.rider.domain.RiderAvailabilityStatus;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.rider.repository.RiderAvailabilityRepository;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class RiderAvailabilityService {

    private final RiderRepository riderRepository;
    private final RiderAvailabilityRepository availabilityRepository;
    private final RiderLocationStore locationStore;
    private final Clock clock;

    public RiderAvailabilityService(
            RiderRepository riderRepository,
            RiderAvailabilityRepository availabilityRepository,
            RiderLocationStore locationStore,
            Clock clock) {
        this.riderRepository = riderRepository;
        this.availabilityRepository = availabilityRepository;
        this.locationStore = locationStore;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RiderAvailabilityResponse getAvailability(UUID riderId, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }

        UUID ownerUserId = riderRepository.findOwnerUserIdByRiderId(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));
        if (principal.role() != UserRole.ADMIN
                && !(principal.role() == UserRole.RIDER && ownerUserId.equals(principal.id()))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot view another rider's availability");
        }

        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));
        return availabilityRepository.findByRiderId(riderId)
                .map(availability -> RiderAvailabilityResponse.from(availability, rider.getMaxConcurrentOrders()))
                .orElseGet(() -> new RiderAvailabilityResponse(
                        riderId, RiderAvailabilityStatus.OFFLINE.name(), (short) 0,
                        rider.getMaxConcurrentOrders(), null, null));
    }

    @Transactional
    public RiderAvailabilityResponse updateAvailability(
            UUID riderId,
            RiderAvailabilityRequest request,
            AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }

        UUID ownerUserId = riderRepository.findOwnerUserIdByRiderId(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));

        if (principal.role() != UserRole.ADMIN
                && !(principal.role() == UserRole.RIDER && ownerUserId.equals(principal.id()))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot update another rider's availability");
        }

        RiderAvailabilityStatus nextStatus = request.status();
        if (nextStatus != RiderAvailabilityStatus.ONLINE
                && nextStatus != RiderAvailabilityStatus.OFFLINE
                && nextStatus != RiderAvailabilityStatus.BUSY) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Unsupported availability status: " + nextStatus);
        }

        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));

        Instant now = clock.instant();
        RiderAvailability availability = availabilityRepository.findByRiderIdForUpdate(riderId)
                .orElseGet(() -> RiderAvailability.online(rider, now));

        // Riders with active deliveries must not go OFFLINE or claim free ONLINE status while at capacity.
        if (availability.getActiveOrderCount() > 0 && nextStatus == RiderAvailabilityStatus.OFFLINE) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.INVALID_ORDER_TRANSITION,
                    "Rider cannot go OFFLINE while active deliveries are assigned");
        }
        if (availability.getActiveOrderCount() >= rider.getMaxConcurrentOrders()
                && nextStatus == RiderAvailabilityStatus.ONLINE) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.INVALID_ORDER_TRANSITION,
                    "Rider is at full delivery capacity and cannot switch to ONLINE");
        }

        availability.updateStatus(nextStatus, now);
        RiderAvailability saved = availabilityRepository.save(availability);

        if (nextStatus == RiderAvailabilityStatus.OFFLINE) {
            try {
                locationStore.removeRider(riderId);
            } catch (DataAccessException ignored) {
                // PostgreSQL remains source of truth; cleanup scheduler reconciles Redis.
            }
        }

        return RiderAvailabilityResponse.from(saved, rider.getMaxConcurrentOrders());
    }
}
