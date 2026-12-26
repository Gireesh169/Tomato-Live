package com.tomatolive.modules.payment.domain;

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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "payment_webhook_events",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_payment_webhook_provider_event",
                columnNames = {"provider", "provider_event_id"}))
public class PaymentWebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "provider", nullable = false, length = 64)
    private String provider;

    @Column(name = "provider_event_id", nullable = false, length = 191)
    private String providerEventId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id")
    private Payment payment;

    @Column(name = "event_type", nullable = false, length = 120)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "signature_verified", nullable = false)
    private boolean signatureVerified;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, length = 32)
    private WebhookProcessingStatus processingStatus;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    protected PaymentWebhookEvent() {
    }

    public static PaymentWebhookEvent create(
            UUID id,
            String provider,
            String providerEventId,
            String eventType,
            String payload,
            boolean signatureVerified,
            WebhookProcessingStatus status,
            Instant receivedAt) {
        PaymentWebhookEvent event = new PaymentWebhookEvent();
        event.id = id;
        event.provider = provider;
        event.providerEventId = providerEventId;
        event.eventType = eventType;
        event.payload = payload;
        event.signatureVerified = signatureVerified;
        event.processingStatus = status;
        event.receivedAt = receivedAt;
        return event;
    }

    public void markProcessed(Payment payment, Instant processedAt) {
        this.payment = payment;
        this.processingStatus = WebhookProcessingStatus.PROCESSED;
        this.errorMessage = null;
        this.processedAt = processedAt;
    }

    public void markIgnored(Instant processedAt) {
        this.processingStatus = WebhookProcessingStatus.IGNORED;
        this.processedAt = processedAt;
    }

    public void markFailed(String errorMessage, Instant processedAt) {
        this.processingStatus = WebhookProcessingStatus.FAILED;
        this.errorMessage = errorMessage;
        this.processedAt = processedAt;
    }

    @PrePersist
    void onCreate() {
        if (this.receivedAt == null) {
            this.receivedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getProvider() {
        return provider;
    }

    public String getProviderEventId() {
        return providerEventId;
    }

    public Payment getPayment() {
        return payment;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public boolean isSignatureVerified() {
        return signatureVerified;
    }

    public WebhookProcessingStatus getProcessingStatus() {
        return processingStatus;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }
}
