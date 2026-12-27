package com.tomatolive.modules.dispatch.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tomatolive.modules.rider.config.RiderLocationProperties;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Automatically re-enqueues unassigned READY_FOR_PICKUP orders (for example, orders whose
 * initial dispatch exhausted retries and landed in the DLQ while no rider was online) once
 * an eligible, non-exhausted ONLINE rider with a fresh heartbeat becomes available.
 *
 * Uses PostgreSQL FOR UPDATE SKIP LOCKED and routes strictly through the transactional
 * outbox -> RabbitMQ -> DispatchWorker pipeline so no eligibility or capacity check is bypassed.
 */
@Component
@ConditionalOnProperty(prefix = "app.dispatch", name = "worker-enabled", havingValue = "true", matchIfMissing = false)
public class ReadyOrderRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReadyOrderRecoveryScheduler.class);

    private static final String FIND_RECOVERABLE_ORDERS_SQL = """
            SELECT o.id, o.restaurant_id
              FROM orders o
             WHERE o.status = 'READY_FOR_PICKUP'
               AND NOT EXISTS (
                   SELECT 1
                     FROM rider_assignments ra
                    WHERE ra.order_id = o.id
                      AND ra.status IN ('ASSIGNED', 'PICKED_UP')
               )
               AND NOT EXISTS (
                   SELECT 1
                     FROM dispatch_offers dof
                    WHERE dof.order_id = o.id
                      AND dof.status = 'PENDING'
                      AND dof.expires_at > ?
               )
               AND NOT EXISTS (
                   SELECT 1
                     FROM outbox_events oe
                    WHERE oe.aggregate_id = o.id
                      AND oe.event_type = ?
                      AND (
                          oe.status IN ('PENDING', 'FAILED')
                          OR oe.created_at >= ?
                      )
               )
               AND EXISTS (
                   SELECT 1
                     FROM riders r
                     JOIN rider_availability av ON av.rider_id = r.id
                    WHERE r.onboarding_status = 'ACTIVE'
                      AND av.status = 'ONLINE'
                      AND av.last_heartbeat_at >= ?
                      AND av.active_order_count < r.max_concurrent_orders
                      AND NOT EXISTS (
                          SELECT 1
                            FROM dispatch_offers dof
                           WHERE dof.order_id = o.id
                             AND dof.rider_id = r.id
                             AND dof.status IN ('REJECTED', 'EXPIRED')
                      )
               )
             ORDER BY o.ready_at ASC NULLS LAST, o.created_at ASC
             LIMIT ?
             FOR UPDATE OF o SKIP LOCKED
            """;

    private record RecoverableOrder(UUID orderId, UUID restaurantId) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final DispatchService dispatchService;
    private final RiderLocationProperties locationProperties;
    private final Clock clock;
    private final Duration cooldown;
    private final int batchSize;

    public ReadyOrderRecoveryScheduler(
            JdbcTemplate jdbcTemplate,
            DispatchService dispatchService,
            RiderLocationProperties locationProperties,
            Clock clock,
            @Value("${app.dispatch.recovery-cooldown-ms:30000}") long cooldownMs,
            @Value("${app.dispatch.recovery-batch-size:20}") int batchSize) {
        this.jdbcTemplate = jdbcTemplate;
        this.dispatchService = dispatchService;
        this.locationProperties = locationProperties;
        this.clock = clock;
        this.cooldown = Duration.ofMillis(Math.max(1000L, cooldownMs));
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(fixedDelayString = "${app.dispatch.recovery-scan-ms:10000}")
    @Transactional
    public int recoverUnassignedReadyOrders() {
        Instant now = clock.instant();
        Instant minHeartbeatAt = now.minus(locationProperties.heartbeatTimeout());
        Instant cooldownCutoff = now.minus(cooldown);

        List<RecoverableOrder> recoverable = jdbcTemplate.query(
                FIND_RECOVERABLE_ORDERS_SQL,
                (rs, rowNum) -> new RecoverableOrder(
                        rs.getObject("id", UUID.class),
                        rs.getObject("restaurant_id", UUID.class)),
                Timestamp.from(now),
                DispatchOutboxPublisher.EVENT_ORDER_READY,
                Timestamp.from(cooldownCutoff),
                Timestamp.from(minHeartbeatAt),
                batchSize);

        if (recoverable.isEmpty()) {
            return 0;
        }

        for (RecoverableOrder order : recoverable) {
            String traceId = "recovery-" + order.orderId();
            dispatchService.enqueueOrderReadyOutbox(order.orderId(), order.restaurantId(), 0, traceId, now);
            log.info("dispatch_event=ORDER_READY_ENQUEUED orderId={} restaurantId={} source=RECOVERY traceId={}",
                    order.orderId(), order.restaurantId(), traceId);
        }
        return recoverable.size();
    }
}
