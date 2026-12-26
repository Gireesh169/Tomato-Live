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
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_offers")
public class DispatchOffer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rider_id", nullable = false)
    private Rider rider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DispatchOfferStatus status;

    @Column(name = "distance_meters")
    private Integer distanceMeters;

    @Column(name = "estimated_payout_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal estimatedPayoutAmount = BigDecimal.ZERO;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    @Column(name = "offered_at", nullable = false)
    private Instant offeredAt;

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

    protected DispatchOffer() {
    }

    public static DispatchOffer pending(
            Order order,
            Rider rider,
            Integer distanceMeters,
            BigDecimal estimatedPayoutAmount,
            String currency,
            Instant offeredAt,
            Instant expiresAt) {
        DispatchOffer offer = new DispatchOffer();
        offer.order = order;
        offer.rider = rider;
        offer.status = DispatchOfferStatus.PENDING;
        offer.distanceMeters = distanceMeters;
        offer.estimatedPayoutAmount = estimatedPayoutAmount != null ? estimatedPayoutAmount : BigDecimal.ZERO;
        offer.currency = currency;
        offer.offeredAt = offeredAt;
        offer.expiresAt = expiresAt;
        return offer;
    }

    public boolean isExpiredAt(Instant now) {
        return !this.expiresAt.isAfter(now);
    }

    public void markAccepted(Instant now) {
        this.status = DispatchOfferStatus.ACCEPTED;
        this.respondedAt = now;
        this.updatedAt = now;
    }

    public void markRejected(Instant now) {
        this.status = DispatchOfferStatus.REJECTED;
        this.respondedAt = now;
        this.updatedAt = now;
    }

    public void markExpired(Instant now) {
        this.status = DispatchOfferStatus.EXPIRED;
        this.respondedAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (this.offeredAt == null) {
            this.offeredAt = now;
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

    public DispatchOfferStatus getStatus() {
        return status;
    }

    public Integer getDistanceMeters() {
        return distanceMeters;
    }

    public BigDecimal getEstimatedPayoutAmount() {
        return estimatedPayoutAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public Instant getOfferedAt() {
        return offeredAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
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
