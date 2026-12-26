-- Phase 1 Razorpay integration (V12): store provider order IDs separately from provider payment IDs.
-- Razorpay issues an order ID (order_...) before payment completes and a payment ID (pay_...) after.

ALTER TABLE payments
    ADD COLUMN provider_order_id VARCHAR(191);

CREATE UNIQUE INDEX uq_payments_provider_order_id
    ON payments (provider, provider_order_id)
    WHERE provider_order_id IS NOT NULL;
