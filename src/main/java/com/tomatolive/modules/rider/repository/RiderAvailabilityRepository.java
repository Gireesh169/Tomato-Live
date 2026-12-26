package com.tomatolive.modules.rider.repository;

import com.tomatolive.modules.rider.domain.RiderAvailability;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface RiderAvailabilityRepository extends JpaRepository<RiderAvailability, UUID> {

    Optional<RiderAvailability> findByRiderId(UUID riderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ra FROM RiderAvailability ra WHERE ra.rider.id = :riderId")
    Optional<RiderAvailability> findByRiderIdForUpdate(@Param("riderId") UUID riderId);
}
