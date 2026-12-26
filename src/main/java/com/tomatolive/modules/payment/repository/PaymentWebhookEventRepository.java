package com.tomatolive.modules.payment.repository;

import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {

    Optional<PaymentWebhookEvent> findByProviderAndProviderEventId(String provider, String providerEventId);

    /**
     * Atomically reserves a (provider, provider_event_id) record without poisoning the active
     * PostgreSQL transaction on duplicate or concurrent deliveries. Returns 1 if inserted, 0 if duplicate.
     */
    @Modifying
    @Query(value = """
            INSERT INTO payment_webhook_events (
                id, provider, provider_event_id, event_type, payload,
                signature_verified, processing_status, received_at
            )
            VALUES (
                :id, :provider, :providerEventId, :eventType, CAST(:payload AS jsonb),
                true, 'RECEIVED', :receivedAt
            )
            ON CONFLICT (provider, provider_event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("provider") String provider,
            @Param("providerEventId") String providerEventId,
            @Param("eventType") String eventType,
            @Param("payload") String payload,
            @Param("receivedAt") Instant receivedAt);
}
