package com.tomatolive.modules.evaluation.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Read-only operational evaluation endpoint (ADMIN only) reporting real invariant counters
 * straight from PostgreSQL without exposing PII or credentials.
 */
@RestController
@RequestMapping("/api/evaluation")
@Tag(name = "Evaluation", description = "Operational invariant checks and live counters (ADMIN only)")
public class EvaluationController {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public EvaluationController(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @GetMapping("/metrics")
    @Operation(summary = "Return authoritative PostgreSQL invariant counters for evaluation and QA")
    public ResponseEntity<Map<String, Object>> metrics() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("evaluatedAt", Instant.now(clock).toString());
        result.put("totalOrders", count("SELECT COUNT(*) FROM orders"));
        result.put("activeAssignments", count(
                "SELECT COUNT(*) FROM rider_assignments WHERE status IN ('ASSIGNED', 'PICKED_UP')"));
        result.put("pendingOffers", count("SELECT COUNT(*) FROM dispatch_offers WHERE status = 'PENDING'"));
        result.put("doubleActiveAssignments", count("""
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM rider_assignments
                     WHERE status IN ('ASSIGNED', 'PICKED_UP')
                     GROUP BY order_id HAVING COUNT(*) > 1
                ) dup
                """));
        result.put("capacityViolations", count("""
                SELECT COUNT(*) FROM rider_availability ra
                  JOIN riders r ON r.id = ra.rider_id
                 WHERE ra.active_order_count > r.max_concurrent_orders OR ra.active_order_count < 0
                """));
        // Only order.ready is consumed by the dispatch publisher. Other domain events are
        // persisted for integration/audit purposes and must not inflate the dispatch backlog.
        result.put("outboxPendingBacklog", count("""
                SELECT COUNT(*) FROM outbox_events
                 WHERE event_type = 'order.ready' AND status IN ('PENDING', 'FAILED')
                """));
        result.put("outboxOtherPendingEvents", count("""
                SELECT COUNT(*) FROM outbox_events
                 WHERE event_type <> 'order.ready' AND status IN ('PENDING', 'FAILED')
                """));
        result.put("outboxDeadLetters", count(
                "SELECT COUNT(*) FROM outbox_events WHERE status = 'DEAD_LETTER'"));
        result.put("onlineRiders", count(
                "SELECT COUNT(*) FROM rider_availability WHERE status = 'ONLINE'"));
        return ResponseEntity.ok(result);
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value != null ? value : 0L;
    }
}
