package com.tomatolive.modules.order.domain;

import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.restaurant.domain.Restaurant;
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

/**
 * Core order aggregate. Constantly changing rider GPS coordinates are NEVER stored here;
 * {@code deliveryLatitude}/{@code deliveryLongitude} are the immutable drop-off destination snapshot at placement time.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_number", nullable = false, unique = true, length = 32)
    private String orderNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "restaurant_id", nullable = false)
    private Restaurant restaurant;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OrderStatus status;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    @Column(name = "subtotal_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal subtotalAmount;

    @Column(name = "delivery_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal deliveryFeeAmount = BigDecimal.ZERO;

    @Column(name = "tax_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxAmount = BigDecimal.ZERO;

    @Column(name = "discount_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "delivery_address_line", nullable = false, length = 255)
    private String deliveryAddressLine;

    @Column(name = "delivery_city", nullable = false, length = 100)
    private String deliveryCity;

    @Column(name = "delivery_postal_code", nullable = false, length = 32)
    private String deliveryPostalCode;

    @Column(name = "delivery_latitude", nullable = false)
    private double deliveryLatitude;

    @Column(name = "delivery_longitude", nullable = false)
    private double deliveryLongitude;

    @Column(name = "customer_notes", columnDefinition = "text")
    private String customerNotes;

    @Column(name = "placed_at")
    private Instant placedAt;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() {
    }

    public static Order place(
            String orderNumber,
            Customer customer,
            Restaurant restaurant,
            String currency,
            BigDecimal subtotalAmount,
            BigDecimal deliveryFeeAmount,
            BigDecimal taxAmount,
            BigDecimal discountAmount,
            String deliveryAddressLine,
            String deliveryCity,
            String deliveryPostalCode,
            double deliveryLatitude,
            double deliveryLongitude,
            String customerNotes,
            Instant placedAt) {
        Order o = new Order();
        o.orderNumber = orderNumber;
        o.customer = customer;
        o.restaurant = restaurant;
        o.status = OrderStatus.PENDING_PAYMENT;
        o.currency = currency;
        o.subtotalAmount = subtotalAmount;
        o.deliveryFeeAmount = deliveryFeeAmount;
        o.taxAmount = taxAmount;
        o.discountAmount = discountAmount;
        o.totalAmount = subtotalAmount.add(deliveryFeeAmount).add(taxAmount).subtract(discountAmount);
        o.deliveryAddressLine = deliveryAddressLine;
        o.deliveryCity = deliveryCity;
        o.deliveryPostalCode = deliveryPostalCode;
        o.deliveryLatitude = deliveryLatitude;
        o.deliveryLongitude = deliveryLongitude;
        o.customerNotes = customerNotes;
        o.placedAt = placedAt;
        return o;
    }

    public void transitionTo(OrderStatus next, String reason, Instant now) {
        OrderStateMachine.assertCanTransition(this.status, next);
        this.status = next;
        this.updatedAt = now;
        switch (next) {
            case CONFIRMED -> this.confirmedAt = now;
            case READY_FOR_PICKUP -> this.readyAt = now;
            case DELIVERED -> this.deliveredAt = now;
            case CANCELLED, REJECTED -> {
                this.cancelledAt = now;
                this.cancellationReason = reason;
            }
            case FAILED -> this.cancellationReason = reason;
            default -> {
                // PREPARING, OUT_FOR_DELIVERY, PENDING_PAYMENT
            }
        }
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

    public String getOrderNumber() {
        return orderNumber;
    }

    public Customer getCustomer() {
        return customer;
    }

    public Restaurant getRestaurant() {
        return restaurant;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getSubtotalAmount() {
        return subtotalAmount;
    }

    public BigDecimal getDeliveryFeeAmount() {
        return deliveryFeeAmount;
    }

    public BigDecimal getTaxAmount() {
        return taxAmount;
    }

    public BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getDeliveryAddressLine() {
        return deliveryAddressLine;
    }

    public String getDeliveryCity() {
        return deliveryCity;
    }

    public String getDeliveryPostalCode() {
        return deliveryPostalCode;
    }

    public double getDeliveryLatitude() {
        return deliveryLatitude;
    }

    public double getDeliveryLongitude() {
        return deliveryLongitude;
    }

    public String getCustomerNotes() {
        return customerNotes;
    }

    public Instant getPlacedAt() {
        return placedAt;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public Instant getReadyAt() {
        return readyAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public String getCancellationReason() {
        return cancellationReason;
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

    public boolean markConfirmed(Instant now) {
        if (this.status == OrderStatus.CONFIRMED) {
            return false;
        }
        if (this.status != OrderStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("Cannot confirm order in status " + this.status);
        }
        this.status = OrderStatus.CONFIRMED;
        this.confirmedAt = now;
        this.updatedAt = now;
        return true;
    }

    public boolean markPaymentFailed(Instant now, String reason) {
        if (this.status == OrderStatus.FAILED) {
            return false;
        }
        if (this.status != OrderStatus.PENDING_PAYMENT) {
            return false;
        }
        this.status = OrderStatus.FAILED;
        this.cancellationReason = reason;
        this.updatedAt = now;
        return true;
    }

    public boolean markReadyForPickup(Instant now) {
        if (this.status == OrderStatus.READY_FOR_PICKUP) {
            return false;
        }
        if (this.status != OrderStatus.CONFIRMED && this.status != OrderStatus.PREPARING) {
            throw new IllegalStateException("Cannot mark order ready from status " + this.status);
        }
        this.status = OrderStatus.READY_FOR_PICKUP;
        this.readyAt = now;
        this.updatedAt = now;
        return true;
    }
}
