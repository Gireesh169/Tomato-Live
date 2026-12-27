package com.tomatolive.modules.dispatch.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * Atomic PostgreSQL-backed rider capacity reservation.
 * Redis locks are optional contention reducers; PostgreSQL row locking + triggers are the final source of truth.
 */
@Service
public class RiderCapacityReservationService {

    private static final Logger log = LoggerFactory.getLogger(RiderCapacityReservationService.class);

    private static final String RESERVE_SQL = """
            UPDATE rider_availability ra
               SET active_order_count = ra.active_order_count + 1,
                   status = CASE
                       WHEN ra.active_order_count + 1 >= r.max_concurrent_orders THEN 'BUSY'
                       ELSE 'ONLINE'
                   END,
                   version = ra.version + 1,
                   updated_at = ?
              FROM riders r
             WHERE ra.rider_id = r.id
               AND ra.rider_id = ?
               AND r.onboarding_status = 'ACTIVE'
               AND ra.status = 'ONLINE'
               AND ra.last_heartbeat_at >= ?
               AND ra.active_order_count < r.max_concurrent_orders
            """;

    private static final String RELEASE_SQL = """
            UPDATE rider_availability ra
               SET active_order_count = GREATEST(ra.active_order_count - 1, 0),
                   status = CASE
                       WHEN ra.last_heartbeat_at >= ? AND ra.status IN ('ONLINE', 'BUSY') THEN 'ONLINE'
                       ELSE 'OFFLINE'
                   END,
                   version = ra.version + 1,
                   updated_at = ?
             WHERE ra.rider_id = ?
               AND ra.active_order_count > 0
            """;

    private final JdbcTemplate jdbcTemplate;

    public RiderCapacityReservationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public boolean tryReserve(UUID riderId, Instant now, Instant minHeartbeatAt) {
        int updated = jdbcTemplate.update(
                RESERVE_SQL,
                Timestamp.from(now),
                riderId,
                Timestamp.from(minHeartbeatAt));
        if (updated == 1) {
            log.debug("dispatch_event=RIDER_CAPACITY_RESERVED riderId={} reservedSlots=1", riderId);
            return true;
        }
        log.debug("dispatch_event=RIDER_CAPACITY_NOT_RESERVED riderId={} minHeartbeatAt={}", riderId, minHeartbeatAt);
        return false;
    }

    @Transactional
    public boolean tryReserveBatch(UUID riderId, int slotCount, Instant now, Instant minHeartbeatAt) {
        if (slotCount < 1) {
            return false;
        }
        String sql = """
                UPDATE rider_availability ra
                   SET active_order_count = ra.active_order_count + ?,
                       status = CASE
                           WHEN ra.active_order_count + ? >= r.max_concurrent_orders THEN 'BUSY'
                           ELSE 'ONLINE'
                       END,
                       version = ra.version + 1,
                       updated_at = ?
                  FROM riders r
                 WHERE ra.rider_id = r.id
                   AND ra.rider_id = ?
                   AND r.onboarding_status = 'ACTIVE'
                   AND ra.status = 'ONLINE'
                   AND ra.last_heartbeat_at >= ?
                   AND ra.active_order_count + ? <= r.max_concurrent_orders
                """;
        int updated = jdbcTemplate.update(
                sql,
                slotCount,
                slotCount,
                Timestamp.from(now),
                riderId,
                Timestamp.from(minHeartbeatAt),
                slotCount);
        return updated == 1;
    }

    @Transactional
    public boolean release(UUID riderId, Instant now, Instant minHeartbeatAt) {
        int updated = jdbcTemplate.update(
                RELEASE_SQL,
                Timestamp.from(minHeartbeatAt),
                Timestamp.from(now),
                riderId);
        return updated == 1;
    }
}
