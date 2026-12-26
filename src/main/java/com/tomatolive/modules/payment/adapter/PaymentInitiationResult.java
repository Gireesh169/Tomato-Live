package com.tomatolive.modules.payment.adapter;

/**
 * Public-only checkout metadata returned to the frontend when initiating a payment.
 * NEVER place provider secret keys in this DTO.
 */
public record PaymentInitiationResult(
        String provider,
        String providerOrderId,
        String providerPaymentId,
        String currency,
        String clientSecret,
        String status
) {
    public static PaymentInitiationResult pending(
            String provider,
            String providerOrderId,
            String currency) {
        return new PaymentInitiationResult(
                provider,
                providerOrderId,
                null,
                currency,
                null,
                "PENDING");
    }
}
