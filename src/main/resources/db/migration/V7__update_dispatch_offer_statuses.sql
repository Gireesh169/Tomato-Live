-- Phase 5 (V7): Align dispatch_offers status lifecycle to PENDING -> ACCEPTED / REJECTED / EXPIRED / CANCELLED
-- and ensure at most ONE active PENDING offer per order at any time.

ALTER TABLE dispatch_offers DROP CONSTRAINT IF EXISTS chk_dispatch_offers_status;
DROP INDEX IF EXISTS uq_dispatch_offers_open_order_rider;

UPDATE dispatch_offers SET status = 'PENDING' WHERE status = 'OFFERED';
UPDATE dispatch_offers SET status = 'REJECTED' WHERE status = 'DECLINED';

ALTER TABLE dispatch_offers
    ADD CONSTRAINT chk_dispatch_offers_status
    CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED'));

CREATE UNIQUE INDEX uq_dispatch_offers_pending_order
    ON dispatch_offers (order_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_dispatch_offers_pending_expiry
    ON dispatch_offers (expires_at ASC)
    WHERE status = 'PENDING';
