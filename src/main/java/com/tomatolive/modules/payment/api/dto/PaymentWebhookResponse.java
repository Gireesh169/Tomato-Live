package com.tomatolive.modules.payment.api.dto;

import java.util.UUID;

public record PaymentWebhookResponse(
        String status,
        String eventId,
        UUID orderId,
        UUID paymentId
) {
    public static PaymentWebhookResponse processed(String eventId, UUID orderId, UUID paymentId) {
        return new PaymentWebhookResponse("processed", eventId, orderId, paymentId);
    }

    public static PaymentWebhookResponse duplicate(String eventId, UUID orderId, UUID paymentId) {
        return new PaymentWebhookResponse("duplicate", eventId, orderId, paymentId);
    }

    public static PaymentWebhookResponse ignored(String eventId, UUID orderId) {
        return new PaymentWebhookResponse("ignored", eventId, orderId, null);
    }
}
