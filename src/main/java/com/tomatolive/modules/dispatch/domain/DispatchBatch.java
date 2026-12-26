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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_batches")
public class DispatchBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private Rider rider;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "primary_order_id", nullable = false)
    private Order primaryOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "secondary_order_id", nullable = false)
    private Order secondaryOrder;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "pickup_separation_meters", nullable = false)
    private double pickupSeparationMeters;

    @Column(name = "detour_ratio", nullable = false)
    private double detourRatio;

    @Column(name = "estimated_window_minutes", nullable = false)
    private int estimatedWindowMinutes;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DispatchBatch() {
    }

    public static DispatchBatch pending(
            Rider rider,
            Order primaryOrder,
            Order secondaryOrder,
            double pickupSeparationMeters,
            double detourRatio,
            int estimatedWindowMinutes,
            Instant expiresAt,
            Instant now) {
        DispatchBatch b = new DispatchBatch();
        b.rider = rider;
        b.primaryOrder = primaryOrder;
        b.secondaryOrder = secondaryOrder;
        b.status = "PENDING";
        b.pickupSeparationMeters = pickupSeparationMeters;
        b.detourRatio = detourRatio;
        b.estimatedWindowMinutes = estimatedWindowMinutes;
        b.expiresAt = expiresAt;
        b.createdAt = now;
        b.updatedAt = now;
        return b;
    }

    public void markAccepted(Instant now) {
        this.status = "ACCEPTED";
        this.respondedAt = now;
        this.updatedAt = now;
    }

    public void markRejected(Instant now) {
        this.status = "REJECTED";
        this.respondedAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Rider getRider() {
        return rider;
    }

    public Order getPrimaryOrder() {
        return primaryOrder;
    }

    public Order getSecondaryOrder() {
        return secondaryOrder;
    }

    public String getStatus() {
        return status;
    }

    public double getPickupSeparationMeters() {
        return pickupSeparationMeters;
    }

    public double getDetourRatio() {
        return detourRatio;
    }

    public int getEstimatedWindowMinutes() {
        return estimatedWindowMinutes;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }
}
