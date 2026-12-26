package com.tomatolive.modules.rider.repository;

import com.tomatolive.modules.rider.domain.Rider;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface RiderRepository extends JpaRepository<Rider, UUID> {

    @Query("SELECT r.user.id FROM Rider r WHERE r.id = :riderId")
    Optional<UUID> findOwnerUserIdByRiderId(@Param("riderId") UUID riderId);

    Optional<Rider> findByUserId(UUID userId);

    boolean existsByPhone(String phone);
}
