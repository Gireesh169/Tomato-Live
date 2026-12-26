package com.tomatolive.modules.payment.adapter;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentInitiationRequest(
        UUID orderId,
        BigDecimal amount,
        String currency,
        String idempotencyKey
) {
}
