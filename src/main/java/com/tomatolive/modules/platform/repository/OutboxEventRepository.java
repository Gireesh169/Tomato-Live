package com.tomatolive.modules.platform.repository;

import com.tomatolive.modules.platform.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Horizontal-replica-safe batch claim using PostgreSQL SKIP LOCKED.
     */
    @Query(value = """
            SELECT * FROM outbox_events
             WHERE event_type = :eventType
               AND status IN ('PENDING', 'FAILED')
               AND next_attempt_at <= :now
             ORDER BY next_attempt_at ASC, created_at ASC
             LIMIT :batchSize
             FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> claimReadyEvents(
            @Param("eventType") String eventType,
            @Param("now") Instant now,
            @Param("batchSize") int batchSize);
}
