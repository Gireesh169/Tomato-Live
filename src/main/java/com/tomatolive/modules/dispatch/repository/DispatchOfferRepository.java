package com.tomatolive.modules.dispatch.repository;

import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchOfferRepository extends JpaRepository<DispatchOffer, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DispatchOffer o JOIN FETCH o.order ord JOIN FETCH ord.restaurant JOIN FETCH o.rider WHERE o.id = :offerId")
    Optional<DispatchOffer> findByIdForUpdate(@Param("offerId") UUID offerId);

    boolean existsByOrderIdAndStatusAndExpiresAtAfter(UUID orderId, DispatchOfferStatus status, Instant now);

    @Query("SELECT o.rider.id FROM DispatchOffer o WHERE o.order.id = :orderId AND o.status IN ('REJECTED', 'EXPIRED')")
    List<UUID> findExhaustedRiderIdsByOrderId(@Param("orderId") UUID orderId);

    @Query("SELECT o FROM DispatchOffer o JOIN FETCH o.order WHERE o.rider.id = :riderId AND o.status = 'PENDING' AND o.expiresAt > :now ORDER BY o.expiresAt ASC")
    List<DispatchOffer> findActivePendingOffersForRider(@Param("riderId") UUID riderId, @Param("now") Instant now);

    @Query("SELECT o FROM DispatchOffer o JOIN FETCH o.order WHERE o.rider.id = :riderId ORDER BY o.offeredAt DESC")
    List<DispatchOffer> findAllOffersForRider(@Param("riderId") UUID riderId);

    @Query(value = """
            SELECT id FROM dispatch_offers
             WHERE status = 'PENDING' AND expires_at <= :now
             ORDER BY expires_at ASC
             LIMIT :batchSize
            """, nativeQuery = true)
    List<UUID> findExpiredPendingOfferIds(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /**
     * Atomic conditional transition preventing double-release when expiry races with accept/reject.
     */
    @Modifying
    @Query("""
            UPDATE DispatchOffer o
               SET o.status = 'EXPIRED', o.respondedAt = :now, o.updatedAt = :now, o.version = o.version + 1
             WHERE o.id = :offerId AND o.status = 'PENDING' AND o.expiresAt <= :now
            """)
    int markExpiredIfStillPending(@Param("offerId") UUID offerId, @Param("now") Instant now);
}
