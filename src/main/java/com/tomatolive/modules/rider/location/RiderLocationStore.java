package com.tomatolive.modules.rider.location;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Atomic hot-store contract for live rider locations, heartbeats, and Redis GEO queries.
 */
public interface RiderLocationStore {

    enum IngestOutcome {
        ACCEPTED,
        STALE_SEQUENCE,
        OUT_OF_ORDER_TIMESTAMP
    }

    record LiveRiderSnapshot(
            UUID riderId,
            double latitude,
            double longitude,
            long sequenceNumber,
            Instant recordedAt,
            Instant lastHeartbeatAt,
            String status
    ) {
    }

    IngestOutcome recordLocationAtomic(
            UUID riderId,
            double latitude,
            double longitude,
            long sequenceNumber,
            Instant recordedAt,
            Instant serverReceivedAt,
            BigDecimal accuracyMeters,
            BigDecimal speedMps,
            BigDecimal headingDegrees);

    List<NearbyRider> findNearbyOnlineRiders(
            double latitude,
            double longitude,
            double radiusMeters,
            int limit,
            Instant minHeartbeatAt);

    List<UUID> evictExpiredRiders(Instant cutoff, int maxBatch);

    default void removeRider(UUID riderId) {
        // Optional hook for implementations maintaining live GEO/online indexes.
    }

    Optional<LiveRiderSnapshot> getSnapshot(UUID riderId);
}
