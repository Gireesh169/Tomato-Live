package com.tomatolive.modules.payment.adapter;

/**
 * Public-only checkout metadata returned to the frontend when initiating a payment.
 * NEVER place provider secret keys in this DTO.
 */
public record PaymentInitiationResult(
        String provider,
        String providerOrderId,
        String providerPaymentId,
        String publicKeyId,
        Long amountSubunits,
        String currency,
        String clientSecret,
        String status
) {
    public static PaymentInitiationResult forRazorpay(
            String providerOrderId,
            String publicKeyId,
            long amountSubunits,
            String currency,
            String status) {
        return new PaymentInitiationResult(
                "razorpay",
                providerOrderId,
                null,
                publicKeyId,
                amountSubunits,
                currency,
                null,
                status);
    }
}
