package com.tomatolive.modules.payment.adapter;

public record PaymentRefundResult(
        String provider,
        String providerRefundId,
        String status
) {
}
