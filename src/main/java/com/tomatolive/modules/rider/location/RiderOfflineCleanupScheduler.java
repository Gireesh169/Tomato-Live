package com.tomatolive.modules.rider.location;

import com.tomatolive.modules.rider.config.RiderLocationProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Periodically evicts riders whose last valid heartbeat exceeded the configured timeout (default 60s)
 * from Redis GEO / online indexes and marks their availability OFFLINE in PostgreSQL.
 */
@Component
public class RiderOfflineCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(RiderOfflineCleanupScheduler.class);
    private static final int CLEANUP_BATCH_SIZE = 500;

    private final RiderLocationStore locationStore;
    private final RiderLocationProperties properties;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final Counter evictionCounter;

    public RiderOfflineCleanupScheduler(
            RiderLocationStore locationStore,
            RiderLocationProperties properties,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            MeterRegistry meterRegistry) {
        this.locationStore = locationStore;
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.evictionCounter = Counter.builder("tomato.rider.location.offline.evictions")
                .description("Riders marked offline due to expired location heartbeat")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.rider-location.cleanup-interval-ms:10000}")
    public int cleanupExpiredRiders() {
        Instant cutoff = clock.instant().minus(properties.heartbeatTimeout());
        List<UUID> evicted;
        try {
            evicted = locationStore.evictExpiredRiders(cutoff, CLEANUP_BATCH_SIZE);
        } catch (DataAccessException ex) {
            log.warn("Skipping rider offline cleanup because Redis is unavailable", ex);
            return 0;
        }

        if (evicted.isEmpty()) {
            return 0;
        }

        evictionCounter.increment(evicted.size());
        log.info("Marked {} riders offline due to heartbeat expiry before {}", evicted.size(), cutoff);

        try {
            // Redis eviction and this PostgreSQL update are separate operations. A fresh GPS
            // ping may arrive after the Redis Lua eviction but before this batch executes.
            // Only mark the rider OFFLINE if PostgreSQL still has an expired heartbeat;
            // otherwise this cleanup pass must not overwrite the newer ONLINE heartbeat.
            jdbcTemplate.batchUpdate(
                    "UPDATE rider_availability SET status = 'OFFLINE', updated_at = NOW() " +
                            "WHERE rider_id = ? AND status IN ('ONLINE', 'BUSY') " +
                            "AND (last_heartbeat_at IS NULL OR last_heartbeat_at <= ?)",
                    evicted,
                    evicted.size(),
                    (ps, riderId) -> {
                        ps.setObject(1, riderId);
                        ps.setTimestamp(2, java.sql.Timestamp.from(cutoff));
                    });
        } catch (DataAccessException ex) {
            log.warn("Failed to sync offline status for {} evicted riders to PostgreSQL", evicted.size(), ex);
        }

        return evicted.size();
    }
}
