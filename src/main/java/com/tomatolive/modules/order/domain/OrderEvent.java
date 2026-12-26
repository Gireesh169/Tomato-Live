package com.tomatolive.modules.order.domain;

import com.tomatolive.modules.auth.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only audit trail for order state transitions (enforced by DB trigger).
 */
@Entity
@Immutable
@Table(name = "order_events")
public class OrderEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @Column(name = "event_type", nullable = false, updatable = false, length = 100)
    private String eventType;

    @Column(name = "from_status", updatable = false, length = 32)
    private String fromStatus;

    @Column(name = "to_status", updatable = false, length = 32)
    private String toStatus;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_user_id", updatable = false)
    private User actorUser;

    @Column(name = "actor_role", updatable = false, length = 32)
    private String actorRole;

    @Column(name = "reason", updatable = false, length = 500)
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String metadata = "{}";

    @Column(name = "trace_id", updatable = false, length = 64)
    private String traceId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected OrderEvent() {
    }

    public static OrderEvent systemEvent(
            Order order,
            String eventType,
            String fromStatus,
            String toStatus,
            String reason,
            String metadataJson,
            String traceId,
            Instant occurredAt) {
        OrderEvent event = new OrderEvent();
        event.order = order;
        event.eventType = eventType;
        event.fromStatus = fromStatus;
        event.toStatus = toStatus;
        event.actorRole = "SYSTEM";
        event.reason = reason;
        event.metadata = metadataJson != null ? metadataJson : "{}";
        event.traceId = traceId;
        event.occurredAt = occurredAt;
        return event;
    }

    public static OrderEvent actorEvent(
            Order order,
            String eventType,
            String fromStatus,
            String toStatus,
            User actorUser,
            String actorRole,
            String reason,
            String metadataJson,
            String traceId,
            Instant occurredAt) {
        OrderEvent event = new OrderEvent();
        event.order = order;
        event.eventType = eventType;
        event.fromStatus = fromStatus;
        event.toStatus = toStatus;
        event.actorUser = actorUser;
        event.actorRole = actorRole;
        event.reason = reason;
        event.metadata = metadataJson != null ? metadataJson : "{}";
        event.traceId = traceId;
        event.occurredAt = occurredAt;
        return event;
    }

    @PrePersist
    void onCreate() {
        if (this.occurredAt == null) {
            this.occurredAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public String getEventType() {
        return eventType;
    }

    public String getFromStatus() {
        return fromStatus;
    }

    public String getToStatus() {
        return toStatus;
    }

    public User getActorUser() {
        return actorUser;
    }

    public String getActorRole() {
        return actorRole;
    }

    public String getReason() {
        return reason;
    }

    public String getMetadata() {
        return metadata;
    }

    public String getTraceId() {
        return traceId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
