package com.tomatolive.modules.payment.adapter;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Local-development-only mock payment provider adapter.
 *
 * <p>Security guarantees:
 * <ul>
 *   <li>Active ONLY when {@code prod} and {@code staging} profiles are NOT active AND
 *       {@code app.payments.webhook.provider=mock}.</li>
 *   <li>Always returns {@code PENDING} on initiation; never marks an order paid during initiation.</li>
 *   <li>Never fabricates refund success.</li>
 *   <li>Final payment completion/failure must flow through the existing signed webhook verification.</li>
 * </ul>
 */
@Component
@Profile("!prod & !staging")
@ConditionalOnProperty(prefix = "app.payments.webhook", name = "provider", havingValue = "mock")
public class MockPaymentProviderAdapter implements PaymentProviderAdapter {

    public static final String PROVIDER_NAME = "mock";

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request) {
        if (request == null || request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount must be strictly positive");
        }
        String currency = (request.currency() == null || request.currency().isBlank())
                ? "INR"
                : request.currency().trim().toUpperCase();
        String providerOrderId = "mock_order_" + UUID.randomUUID().toString().replace("-", "");
        return PaymentInitiationResult.pending(PROVIDER_NAME, providerOrderId, currency);
    }

    @Override
    public PaymentRefundResult refundPayment(PaymentRefundRequest request) {
        throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                "Mock payment provider does not support refunds");
    }
}
