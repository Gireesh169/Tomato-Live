package com.tomatolive.modules.dispatch.domain;

import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.rider.domain.Rider;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rider_assignments")
public class RiderAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private Rider rider;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "dispatch_offer_id", unique = true)
    private DispatchOffer dispatchOffer;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RiderAssignmentStatus status;

    @Column(name = "assigned_at", nullable = false)
    private Instant assignedAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "release_reason", length = 500)
    private String releaseReason;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RiderAssignment() {
    }

    public static RiderAssignment assigned(Order order, Rider rider, DispatchOffer offer, Instant assignedAt) {
        RiderAssignment assignment = new RiderAssignment();
        assignment.order = order;
        assignment.rider = rider;
        assignment.dispatchOffer = offer;
        assignment.status = RiderAssignmentStatus.ASSIGNED;
        assignment.assignedAt = assignedAt;
        return assignment;
    }

    public void markPickedUp(Instant now) {
        if (this.status == RiderAssignmentStatus.ASSIGNED) {
            this.status = RiderAssignmentStatus.PICKED_UP;
            this.pickedUpAt = now;
        }
    }

    public void markDelivered(Instant now) {
        if (this.status == RiderAssignmentStatus.ASSIGNED || this.status == RiderAssignmentStatus.PICKED_UP) {
            if (this.pickedUpAt == null) {
                this.pickedUpAt = now;
            }
            this.status = RiderAssignmentStatus.DELIVERED;
            this.completedAt = now;
        }
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.assignedAt == null) {
            this.assignedAt = now;
        }
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Order getOrder() {
        return order;
    }

    public Rider getRider() {
        return rider;
    }

    public DispatchOffer getDispatchOffer() {
        return dispatchOffer;
    }

    public RiderAssignmentStatus getStatus() {
        return status;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public Instant getPickedUpAt() {
        return pickedUpAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public String getReleaseReason() {
        return releaseReason;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
