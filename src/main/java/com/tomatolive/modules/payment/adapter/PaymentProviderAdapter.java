package com.tomatolive.modules.payment.adapter;

/**
 * Port interface for real payment provider integrations (e.g. Stripe, Razorpay, Adyen).
 * Implementations must communicate with a real provider API and never fabricate payment success.
 */
public interface PaymentProviderAdapter {

    String providerName();

    PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request);

    PaymentRefundResult refundPayment(PaymentRefundRequest request);
}
