package com.tomatolive.modules.payment.adapter;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * No-charge payment adapter for a dedicated public demo deployment.
 * It creates only a PENDING reference; completion still goes through the
 * authenticated, HMAC-signed webhook simulation endpoint.
 */
@Component
@ConditionalOnProperty(prefix = "app", name = "demo-mode", havingValue = "true")
public class DemoPaymentProviderAdapter implements PaymentProviderAdapter {

    public static final String PROVIDER_NAME = "demo";

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request) {
        if (request == null || request.amount() == null
                || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount must be strictly positive");
        }
        String currency = request.currency() == null || request.currency().isBlank()
                ? "INR" : request.currency().trim().toUpperCase();
        String providerOrderId = "demo_order_" + UUID.randomUUID().toString().replace("-", "");
        return PaymentInitiationResult.pending(PROVIDER_NAME, providerOrderId, currency);
    }

    @Override
    public PaymentRefundResult refundPayment(PaymentRefundRequest request) {
        throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                "Demo payment provider does not move money and does not support refunds");
    }
}
