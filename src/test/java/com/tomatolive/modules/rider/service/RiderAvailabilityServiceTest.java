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
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RiderAvailabilityServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T16:30:00Z");

    @Test
    void restoresPersistedAvailabilityAndDefaultsMissingAvailabilityToOffline() {
        RiderRepository riderRepo = mock(RiderRepository.class);
        RiderAvailabilityRepository availRepo = mock(RiderAvailabilityRepository.class);
        RiderLocationStore locationStore = mock(RiderLocationStore.class);
        RiderAvailabilityService service = new RiderAvailabilityService(
                riderRepo, availRepo, locationStore, Clock.fixed(NOW, ZoneOffset.UTC));

        UUID riderId = UUID.randomUUID();
        UUID ownerUserId = UUID.randomUUID();
        Rider rider = newRider(riderId, (short) 2);
        AuthenticatedUser owner = new AuthenticatedUser(ownerUserId, "r@test.local", "hash", UserRole.RIDER, true);
        when(riderRepo.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(ownerUserId));
        when(riderRepo.findById(riderId)).thenReturn(Optional.of(rider));

        when(availRepo.findByRiderId(riderId)).thenReturn(Optional.empty());
        RiderAvailabilityResponse initial = service.getAvailability(riderId, owner);
        assertThat(initial.status()).isEqualTo("OFFLINE");
        assertThat(initial.activeOrderCount()).isZero();
        assertThat(initial.maxConcurrentOrders()).isEqualTo((short) 2);

        RiderAvailability persisted = RiderAvailability.online(rider, NOW);
        when(availRepo.findByRiderId(riderId)).thenReturn(Optional.of(persisted));
        RiderAvailabilityResponse restored = service.getAvailability(riderId, owner);
        assertThat(restored.status()).isEqualTo("ONLINE");
    }

    @Test
    void enforcesOwnershipActiveDeliveryGuardsAndOfflineGeoRemoval() {
        RiderRepository riderRepo = mock(RiderRepository.class);
        RiderAvailabilityRepository availRepo = mock(RiderAvailabilityRepository.class);
        RiderLocationStore locationStore = mock(RiderLocationStore.class);
        RiderAvailabilityService service = new RiderAvailabilityService(
                riderRepo, availRepo, locationStore, Clock.fixed(NOW, ZoneOffset.UTC));

        UUID riderId = UUID.randomUUID();
        UUID ownerUserId = UUID.randomUUID();
        UUID strangerUserId = UUID.randomUUID();

        Rider rider = newRider(riderId, (short) 2);
        RiderAvailability availability = RiderAvailability.online(rider, NOW);

        when(riderRepo.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(ownerUserId));
        when(riderRepo.findById(riderId)).thenReturn(Optional.of(rider));
        when(availRepo.findByRiderIdForUpdate(riderId)).thenReturn(Optional.of(availability));
        when(availRepo.save(any(RiderAvailability.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthenticatedUser owner = new AuthenticatedUser(ownerUserId, "r@test.local", "hash", UserRole.RIDER, true);
        AuthenticatedUser stranger = new AuthenticatedUser(strangerUserId, "s@test.local", "hash", UserRole.RIDER, true);

        // Unauthorized rider denied
        assertThatThrownBy(() -> service.updateAvailability(
                riderId, new RiderAvailabilityRequest(RiderAvailabilityStatus.OFFLINE), stranger))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // Active delivery prevents OFFLINE
        ReflectionTestUtils.setField(availability, "activeOrderCount", (short) 1);
        assertThatThrownBy(() -> service.updateAvailability(
                riderId, new RiderAvailabilityRequest(RiderAvailabilityStatus.OFFLINE), owner))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_ORDER_TRANSITION));

        // Full capacity prevents claiming ONLINE
        ReflectionTestUtils.setField(availability, "activeOrderCount", (short) 2);
        assertThatThrownBy(() -> service.updateAvailability(
                riderId, new RiderAvailabilityRequest(RiderAvailabilityStatus.ONLINE), owner))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_ORDER_TRANSITION));

        // With 0 active deliveries, switching OFFLINE succeeds and removes rider from Redis GEO
        ReflectionTestUtils.setField(availability, "activeOrderCount", (short) 0);
        RiderAvailabilityResponse offline = service.updateAvailability(
                riderId, new RiderAvailabilityRequest(RiderAvailabilityStatus.OFFLINE), owner);
        assertThat(offline.status()).isEqualTo("OFFLINE");
        verify(locationStore).removeRider(riderId);

        // Switching back ONLINE succeeds
        RiderAvailabilityResponse online = service.updateAvailability(
                riderId, new RiderAvailabilityRequest(RiderAvailabilityStatus.ONLINE), owner);
        assertThat(online.status()).isEqualTo("ONLINE");
    }

    private Rider newRider(UUID id, short maxCapacity) {
        try {
            var ctor = Rider.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Rider r = ctor.newInstance();
            ReflectionTestUtils.setField(r, "id", id);
            ReflectionTestUtils.setField(r, "maxConcurrentOrders", maxCapacity);
            return r;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
