package com.tomatolive.modules.rider.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rider_availability")
public class RiderAvailability {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false, unique = true)
    private Rider rider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RiderAvailabilityStatus status;

    @Column(name = "active_order_count", nullable = false)
    private short activeOrderCount;

    @Column(name = "last_heartbeat_at")
    private Instant lastHeartbeatAt;

    @Column(name = "shift_started_at")
    private Instant shiftStartedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RiderAvailability() {
    }

    public static RiderAvailability online(Rider rider, Instant now) {
        RiderAvailability ra = new RiderAvailability();
        ra.rider = rider;
        ra.status = RiderAvailabilityStatus.ONLINE;
        ra.activeOrderCount = 0;
        ra.lastHeartbeatAt = now;
        ra.shiftStartedAt = now;
        ra.updatedAt = now;
        return ra;
    }

    public void updateStatus(RiderAvailabilityStatus nextStatus, Instant now) {
        if (this.status == RiderAvailabilityStatus.OFFLINE && nextStatus == RiderAvailabilityStatus.ONLINE) {
            this.shiftStartedAt = now;
        }
        if (nextStatus == RiderAvailabilityStatus.ONLINE) {
            this.lastHeartbeatAt = now;
        }
        this.status = nextStatus;
        this.updatedAt = now;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Rider getRider() {
        return rider;
    }

    public RiderAvailabilityStatus getStatus() {
        return status;
    }

    public short getActiveOrderCount() {
        return activeOrderCount;
    }

    public Instant getLastHeartbeatAt() {
        return lastHeartbeatAt;
    }

    public Instant getShiftStartedAt() {
        return shiftStartedAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
