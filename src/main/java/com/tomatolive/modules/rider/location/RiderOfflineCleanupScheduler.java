package com.tomatolive.modules.rider.location;

import com.tomatolive.modules.rider.config.RiderLocationProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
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
        List<UUID> expiredCandidates;
        try {
            // Redis is only a candidate index. Never remove a rider from Redis before
            // PostgreSQL confirms that the persisted heartbeat is still expired.
            expiredCandidates = locationStore.evictExpiredRiders(cutoff, CLEANUP_BATCH_SIZE);
        } catch (DataAccessException ex) {
            log.warn("Skipping rider offline cleanup because Redis is unavailable", ex);
            return 0;
        }

        if (expiredCandidates.isEmpty()) {
            return 0;
        }

        final int[] updatedRows;
        try {
            updatedRows = jdbcTemplate.batchUpdate(
                    "UPDATE rider_availability SET status = 'OFFLINE', updated_at = NOW() " +
                            "WHERE rider_id = ? AND status IN ('ONLINE', 'BUSY') " +
                            "AND (last_heartbeat_at IS NULL OR last_heartbeat_at <= ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(java.sql.PreparedStatement ps, int index)
                                throws java.sql.SQLException {
                            ps.setObject(1, expiredCandidates.get(index));
                            ps.setTimestamp(2, java.sql.Timestamp.from(cutoff));
                        }

                        @Override
                        public int getBatchSize() {
                            return expiredCandidates.size();
                        }
                    });
        } catch (DataAccessException ex) {
            // Keep Redis untouched. A later pass can retry after PostgreSQL recovers.
            log.warn("Failed to mark {} expired rider candidates offline in PostgreSQL",
                    expiredCandidates.size(), ex);
            return 0;
        }

        int markedOffline = 0;
        for (int i = 0; i < expiredCandidates.size() && i < updatedRows.length; i++) {
            int rows = updatedRows[i];
            if (rows <= 0 && rows != java.sql.Statement.SUCCESS_NO_INFO) {
                // A fresh heartbeat or availability transition won the race.
                continue;
            }

            UUID riderId = expiredCandidates.get(i);
            markedOffline++;
            try {
                // Remove GEO/heartbeat/online indexes only after the conditional
                // PostgreSQL update proves that this rider is still expired.
                locationStore.removeRider(riderId);
            } catch (DataAccessException ex) {
                log.warn("Rider {} was marked OFFLINE but Redis cleanup failed; it will be retried",
                        riderId, ex);
            }
        }

        if (markedOffline > 0) {
            evictionCounter.increment(markedOffline);
            log.info("Marked {} riders offline after heartbeat expiry before {}", markedOffline, cutoff);
        }
        return markedOffline;
    }
}
