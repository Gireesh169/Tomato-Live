package com.tomatolive.modules.support.domain;

import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.restaurant.domain.Restaurant;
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

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "support_interactions")
public class SupportInteraction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private Order order;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rider_id")
    private Rider rider;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "restaurant_id")
    private Restaurant restaurant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private User createdByUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_agent_user_id")
    private User assignedAgentUser;

    @Column(name = "category", nullable = false, length = 64)
    private String category;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private SupportChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private SupportStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 32)
    private SupportPriority priority;

    @Column(name = "summary", nullable = false, length = 255)
    private String summary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", nullable = false, columnDefinition = "jsonb")
    private String details = "{}";

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SupportInteraction() {
    }

    public static SupportInteraction aiSupport(
            Order order,
            Customer customer,
            User createdByUser,
            String category,
            String summary,
            String detailsJson,
            Instant resolvedAt) {
        SupportInteraction interaction = new SupportInteraction();
        interaction.order = order;
        interaction.customer = customer;
        interaction.createdByUser = createdByUser;
        interaction.category = category;
        interaction.channel = SupportChannel.IN_APP;
        interaction.status = resolvedAt != null ? SupportStatus.RESOLVED : SupportStatus.OPEN;
        interaction.priority = SupportPriority.MEDIUM;
        interaction.summary = summary.length() > 255 ? summary.substring(0, 255) : summary;
        interaction.details = detailsJson != null ? detailsJson : "{}";
        interaction.resolvedAt = resolvedAt;
        return interaction;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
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

    public Customer getCustomer() {
        return customer;
    }

    public Rider getRider() {
        return rider;
    }

    public Restaurant getRestaurant() {
        return restaurant;
    }

    public User getCreatedByUser() {
        return createdByUser;
    }

    public User getAssignedAgentUser() {
        return assignedAgentUser;
    }

    public String getCategory() {
        return category;
    }

    public SupportChannel getChannel() {
        return channel;
    }

    public SupportStatus getStatus() {
        return status;
    }

    public SupportPriority getPriority() {
        return priority;
    }

    public String getSummary() {
        return summary;
    }

    public String getDetails() {
        return details;
    }

    public long getVersion() {
        return version;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
