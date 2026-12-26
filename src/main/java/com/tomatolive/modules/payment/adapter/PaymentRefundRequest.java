package com.tomatolive.modules.payment.adapter;

import java.math.BigDecimal;

public record PaymentRefundRequest(
        String providerPaymentId,
        BigDecimal amount,
        String currency,
        String reason,
        String idempotencyKey
) {
}
