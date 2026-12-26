package com.tomatolive.modules.payment.adapter;

/**
 * Port interface for payment provider integrations.
 * Implementations must never fabricate payment completion during initiation.
 */
public interface PaymentProviderAdapter {

    String providerName();

    PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request);

    PaymentRefundResult refundPayment(PaymentRefundRequest request);
}
