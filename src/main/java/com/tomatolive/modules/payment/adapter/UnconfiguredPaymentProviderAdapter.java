package com.tomatolive.modules.payment.adapter;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Safe fail-fast adapter active when no real external payment provider bean is configured.
 * Prevents inventing fake payment charges while keeping webhook verification operational.
 */
@Component
@ConditionalOnMissingBean(value = PaymentProviderAdapter.class, ignored = UnconfiguredPaymentProviderAdapter.class)
public class UnconfiguredPaymentProviderAdapter implements PaymentProviderAdapter {

    private final String providerName;

    public UnconfiguredPaymentProviderAdapter(PaymentWebhookProperties properties) {
        this.providerName = properties.provider();
    }

    @Override
    public String providerName() {
        return providerName;
    }

    @Override
    public PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request) {
        throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                "No real payment provider adapter is configured for charging");
    }

    @Override
    public PaymentRefundResult refundPayment(PaymentRefundRequest request) {
        throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                "No real payment provider adapter is configured for refunds");
    }
}
