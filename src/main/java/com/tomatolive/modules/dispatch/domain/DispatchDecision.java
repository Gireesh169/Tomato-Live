package com.tomatolive.modules.dispatch.domain;

import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.rider.domain.Rider;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_decisions")
public class DispatchDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "selected_rider_id")
    private Rider selectedRider;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "offer_id")
    private DispatchOffer offer;

    @Column(name = "algorithm_version", nullable = false, length = 32)
    private String algorithmVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "weights", nullable = false, columnDefinition = "jsonb")
    private String weights;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "candidates", nullable = false, columnDefinition = "jsonb")
    private String candidates;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    @Column(name = "decided_at", nullable = false, updatable = false)
    private Instant decidedAt;

    protected DispatchDecision() {
    }

    public static DispatchDecision record(
            Order order,
            Rider selectedRider,
            DispatchOffer offer,
            String algorithmVersion,
            String weightsJson,
            String candidatesJson,
            String reason,
            Instant decidedAt) {
        DispatchDecision decision = new DispatchDecision();
        decision.order = order;
        decision.selectedRider = selectedRider;
        decision.offer = offer;
        decision.algorithmVersion = algorithmVersion;
        decision.weights = weightsJson;
        decision.candidates = candidatesJson;
        decision.reason = reason.length() > 500 ? reason.substring(0, 500) : reason;
        decision.decidedAt = decidedAt;
        return decision;
    }

    @PrePersist
    void onCreate() {
        if (this.decidedAt == null) {
            this.decidedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Rider getSelectedRider() {
        return selectedRider;
    }

    public DispatchOffer getOffer() {
        return offer;
    }

    public String getAlgorithmVersion() {
        return algorithmVersion;
    }

    public String getWeights() {
        return weights;
    }

    public String getCandidates() {
        return candidates;
    }

    public String getReason() {
        return reason;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }
}
