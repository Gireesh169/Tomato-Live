-- Phase 3 (V5): Dispatch offers, rider assignments, and rider location history (latitude/longitude)

CREATE TABLE dispatch_offers (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    rider_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    distance_meters INT,
    estimated_payout_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    currency CHAR(3) NOT NULL,
    offered_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_dispatch_offers_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_dispatch_offers_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE CASCADE,
    CONSTRAINT chk_dispatch_offers_status CHECK (status IN ('OFFERED', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'CANCELLED')),
    CONSTRAINT chk_dispatch_offers_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_dispatch_offers_distance CHECK (distance_meters IS NULL OR distance_meters >= 0),
    CONSTRAINT chk_dispatch_offers_payout CHECK (estimated_payout_amount >= 0),
    CONSTRAINT chk_dispatch_offers_window CHECK (expires_at > offered_at)
);

-- At most one open offer per (order, rider) and at most one accepted offer per order.
CREATE UNIQUE INDEX uq_dispatch_offers_open_order_rider
    ON dispatch_offers (order_id, rider_id)
    WHERE status = 'OFFERED';

CREATE UNIQUE INDEX uq_dispatch_offers_accepted_order
    ON dispatch_offers (order_id)
    WHERE status = 'ACCEPTED';

CREATE INDEX idx_dispatch_offers_rider_status_expires
    ON dispatch_offers (rider_id, status, expires_at ASC);
CREATE INDEX idx_dispatch_offers_order_status
    ON dispatch_offers (order_id, status);

CREATE TABLE rider_assignments (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    rider_id UUID NOT NULL,
    dispatch_offer_id UUID,
    status VARCHAR(32) NOT NULL,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    picked_up_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    release_reason VARCHAR(500),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_rider_assignments_dispatch_offer UNIQUE (dispatch_offer_id),
    CONSTRAINT fk_rider_assignments_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_rider_assignments_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_rider_assignments_offer FOREIGN KEY (dispatch_offer_id) REFERENCES dispatch_offers (id) ON DELETE SET NULL,
    CONSTRAINT chk_rider_assignments_status CHECK (status IN ('ASSIGNED', 'PICKED_UP', 'DELIVERED', 'CANCELLED', 'REASSIGNED'))
);

-- Partial unique index: an order may have at most ONE active assignment at any time,
-- while preserving full historical assignments after cancellation or reassignment.
CREATE UNIQUE INDEX uq_rider_assignments_active_order
    ON rider_assignments (order_id)
    WHERE status IN ('ASSIGNED', 'PICKED_UP');

CREATE INDEX idx_rider_assignments_rider_active
    ON rider_assignments (rider_id, assigned_at DESC)
    WHERE status IN ('ASSIGNED', 'PICKED_UP');

CREATE INDEX idx_rider_assignments_order_history
    ON rider_assignments (order_id, assigned_at DESC);

-- High-volume append-only GPS telemetry.
-- Retention strategy:
--   * BRIN index on recorded_at supports low-overhead time-range scans.
--   * Invoke purge_expired_rider_location_history() on a scheduled job (e.g. nightly, 30-day hot window)
--     after archiving expired slices to cold object storage if required for analytics/compliance.
--   * Once volume exceeds ~50M rows/month, migrate to monthly range partitioning on recorded_at.
CREATE TABLE rider_location_history (
    id UUID PRIMARY KEY,
    rider_id UUID NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_meters NUMERIC(6, 2),
    speed_mps NUMERIC(6, 2),
    heading_degrees NUMERIC(5, 2),
    recorded_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_rider_location_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE CASCADE,
    CONSTRAINT chk_rider_location_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT chk_rider_location_longitude CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT chk_rider_location_accuracy CHECK (accuracy_meters IS NULL OR accuracy_meters >= 0),
    CONSTRAINT chk_rider_location_speed CHECK (speed_mps IS NULL OR speed_mps >= 0),
    CONSTRAINT chk_rider_location_heading CHECK (
        heading_degrees IS NULL OR (heading_degrees >= 0 AND heading_degrees < 360)
    )
);

CREATE INDEX idx_rider_location_rider_recorded
    ON rider_location_history (rider_id, recorded_at DESC);
CREATE INDEX idx_rider_location_coords
    ON rider_location_history (latitude, longitude);
CREATE INDEX idx_rider_location_recorded_brin
    ON rider_location_history USING BRIN (recorded_at);

CREATE OR REPLACE FUNCTION purge_expired_rider_location_history(
    p_retention INTERVAL DEFAULT INTERVAL '30 days',
    p_batch_size INT DEFAULT 10000
)
RETURNS BIGINT AS $$
DECLARE
    v_cutoff TIMESTAMPTZ := NOW() - p_retention;
    v_deleted BIGINT;
BEGIN
    WITH doomed AS (
        SELECT ctid
          FROM rider_location_history
         WHERE recorded_at < v_cutoff
         LIMIT p_batch_size
    )
    DELETE FROM rider_location_history h
     USING doomed d
     WHERE h.ctid = d.ctid;

    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    RETURN v_deleted;
END;
$$ LANGUAGE plpgsql;
