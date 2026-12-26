package com.tomatolive.modules.payment.domain;

import com.tomatolive.modules.order.domain.Order;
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
@Table(name = "payments")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "provider", nullable = false, length = 64)
    private String provider;

    @Column(name = "provider_order_id", length = 191)
    private String providerOrderId;

    @Column(name = "provider_payment_id", length = 191)
    private String providerPaymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentStatus status;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)")
    private String currency;

    @Column(name = "refunded_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal refundedAmount = BigDecimal.ZERO;

    @Column(name = "failure_code", length = 100)
    private String failureCode;

    @Column(name = "failure_message", length = 500)
    private String failureMessage;

    @Column(name = "authorized_at")
    private Instant authorizedAt;

    @Column(name = "captured_at")
    private Instant capturedAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {
    }

    public static Payment pending(Order order, String provider, BigDecimal amount, String currency) {
        Payment payment = new Payment();
        payment.order = order;
        payment.provider = provider;
        payment.status = PaymentStatus.PENDING;
        payment.amount = amount;
        payment.currency = currency;
        payment.refundedAmount = BigDecimal.ZERO;
        return payment;
    }

    public static Payment pendingWithProviderOrder(
            Order order,
            String provider,
            String providerOrderId,
            BigDecimal amount,
            String currency) {
        Payment payment = pending(order, provider, amount, currency);
        payment.providerOrderId = providerOrderId;
        return payment;
    }

    public static Payment captured(
            Order order,
            String provider,
            String providerPaymentId,
            BigDecimal amount,
            String currency,
            Instant capturedAt) {
        Payment payment = new Payment();
        payment.order = order;
        payment.provider = provider;
        payment.providerPaymentId = providerPaymentId;
        payment.status = PaymentStatus.CAPTURED;
        payment.amount = amount;
        payment.currency = currency;
        payment.refundedAmount = BigDecimal.ZERO;
        payment.capturedAt = capturedAt;
        return payment;
    }

    public static Payment failed(
            Order order,
            String provider,
            String providerPaymentId,
            BigDecimal amount,
            String currency,
            String failureCode,
            String failureMessage,
            Instant failedAt) {
        Payment payment = new Payment();
        payment.order = order;
        payment.provider = provider;
        payment.providerPaymentId = providerPaymentId;
        payment.status = PaymentStatus.FAILED;
        payment.amount = amount;
        payment.currency = currency;
        payment.refundedAmount = BigDecimal.ZERO;
        payment.failureCode = failureCode;
        payment.failureMessage = failureMessage;
        payment.failedAt = failedAt;
        return payment;
    }

    public boolean markCaptured(String providerPaymentId, Instant now) {
        if (this.status == PaymentStatus.CAPTURED) {
            return false;
        }
        if (providerPaymentId != null && !providerPaymentId.isBlank()) {
            this.providerPaymentId = providerPaymentId;
        }
        this.status = PaymentStatus.CAPTURED;
        this.capturedAt = now;
        this.failureCode = null;
        this.failureMessage = null;
        this.updatedAt = now;
        return true;
    }

    public boolean markFailed(String failureCode, String failureMessage, Instant now) {
        if (this.status == PaymentStatus.CAPTURED || this.status == PaymentStatus.FAILED) {
            return false;
        }
        this.status = PaymentStatus.FAILED;
        this.failureCode = failureCode;
        this.failureMessage = failureMessage;
        this.failedAt = now;
        this.updatedAt = now;
        return true;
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

    public String getProvider() {
        return provider;
    }

    public String getProviderOrderId() {
        return providerOrderId;
    }

    public void setProviderOrderId(String providerOrderId) {
        this.providerOrderId = providerOrderId;
    }

    public String getProviderPaymentId() {
        return providerPaymentId;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getRefundedAmount() {
        return refundedAmount;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public String getFailureMessage() {
        return failureMessage;
    }

    public Instant getAuthorizedAt() {
        return authorizedAt;
    }

    public Instant getCapturedAt() {
        return capturedAt;
    }

    public Instant getFailedAt() {
        return failedAt;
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
