-- Phase 9 (V8): Explainable dispatch decision records and smart order batching tables

CREATE TABLE dispatch_decisions (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    selected_rider_id UUID,
    offer_id UUID,
    algorithm_version VARCHAR(32) NOT NULL,
    weights JSONB NOT NULL,
    candidates JSONB NOT NULL,
    reason VARCHAR(500) NOT NULL,
    decided_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_dispatch_decisions_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_dispatch_decisions_rider FOREIGN KEY (selected_rider_id) REFERENCES riders (id) ON DELETE SET NULL,
    CONSTRAINT fk_dispatch_decisions_offer FOREIGN KEY (offer_id) REFERENCES dispatch_offers (id) ON DELETE SET NULL
);

CREATE INDEX idx_dispatch_decisions_order_decided ON dispatch_decisions (order_id, decided_at DESC);

CREATE TABLE dispatch_batches (
    id UUID PRIMARY KEY,
    rider_id UUID NOT NULL,
    primary_order_id UUID NOT NULL,
    secondary_order_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    pickup_separation_meters DOUBLE PRECISION NOT NULL,
    detour_ratio DOUBLE PRECISION NOT NULL,
    estimated_window_minutes INT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_dispatch_batches_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_dispatch_batches_primary_order FOREIGN KEY (primary_order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_dispatch_batches_secondary_order FOREIGN KEY (secondary_order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT chk_dispatch_batches_distinct_orders CHECK (primary_order_id <> secondary_order_id),
    CONSTRAINT chk_dispatch_batches_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED')),
    CONSTRAINT chk_dispatch_batches_detour CHECK (detour_ratio >= 1.0),
    CONSTRAINT chk_dispatch_batches_window CHECK (estimated_window_minutes > 0)
);

CREATE UNIQUE INDEX uq_dispatch_batches_pending_primary
    ON dispatch_batches (primary_order_id)
    WHERE status = 'PENDING';

CREATE UNIQUE INDEX uq_dispatch_batches_pending_secondary
    ON dispatch_batches (secondary_order_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_dispatch_batches_rider_status ON dispatch_batches (rider_id, status);
