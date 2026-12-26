package com.tomatolive.modules.payment.adapter;

public record PaymentInitiationResult(
        String provider,
        String providerPaymentId,
        String clientSecret,
        String status
) {
}
