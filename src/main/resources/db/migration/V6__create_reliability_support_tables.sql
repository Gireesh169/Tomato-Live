-- Phase 3 (V6): Immutable order audit log, transactional outbox, idempotency keys, and support interactions

CREATE TABLE order_events (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32),
    actor_user_id UUID,
    actor_role VARCHAR(32),
    reason VARCHAR(500),
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    trace_id VARCHAR(64),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_order_events_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_order_events_actor_user FOREIGN KEY (actor_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_order_events_actor_role CHECK (
        actor_role IS NULL OR actor_role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN', 'SYSTEM')
    )
);

CREATE INDEX idx_order_events_order_occurred ON order_events (order_id, occurred_at ASC);
CREATE INDEX idx_order_events_trace_id ON order_events (trace_id) WHERE trace_id IS NOT NULL;

-- Enforce append-only immutability on order state audit events.
CREATE OR REPLACE FUNCTION prevent_order_events_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'order_events is append-only; % is not permitted', TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_order_events_immutable
    BEFORE UPDATE OR DELETE ON order_events
    FOR EACH ROW
    EXECUTE FUNCTION prevent_order_events_mutation();

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(150) NOT NULL,
    payload JSONB NOT NULL,
    headers JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(32) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_outbox_events_status CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED', 'DEAD_LETTER')),
    CONSTRAINT chk_outbox_events_attempt_count CHECK (attempt_count >= 0)
);

CREATE INDEX idx_outbox_events_poll
    ON outbox_events (next_attempt_at ASC, created_at ASC)
    WHERE status IN ('PENDING', 'FAILED');

CREATE INDEX idx_outbox_events_aggregate
    ON outbox_events (aggregate_type, aggregate_id, created_at DESC);

CREATE TABLE idempotency_keys (
    id UUID PRIMARY KEY,
    scope VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(191) NOT NULL,
    owner_user_id UUID,
    request_hash CHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    response_status INT,
    response_body JSONB,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_idempotency_scope_key_owner UNIQUE NULLS NOT DISTINCT (scope, idempotency_key, owner_user_id),
    CONSTRAINT fk_idempotency_owner_user FOREIGN KEY (owner_user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_idempotency_keys_expires_at ON idempotency_keys (expires_at ASC);

CREATE TABLE support_interactions (
    id UUID PRIMARY KEY,
    order_id UUID,
    customer_id UUID,
    rider_id UUID,
    restaurant_id UUID,
    created_by_user_id UUID NOT NULL,
    assigned_agent_user_id UUID,
    category VARCHAR(64) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    priority VARCHAR(32) NOT NULL,
    summary VARCHAR(255) NOT NULL,
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    version BIGINT NOT NULL DEFAULT 0,
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_support_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE SET NULL,
    CONSTRAINT fk_support_customer FOREIGN KEY (customer_id) REFERENCES customers (id) ON DELETE SET NULL,
    CONSTRAINT fk_support_rider FOREIGN KEY (rider_id) REFERENCES riders (id) ON DELETE SET NULL,
    CONSTRAINT fk_support_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id) ON DELETE SET NULL,
    CONSTRAINT fk_support_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_support_assigned_agent FOREIGN KEY (assigned_agent_user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_support_channel CHECK (channel IN ('IN_APP', 'CHAT', 'EMAIL', 'PHONE', 'SYSTEM')),
    CONSTRAINT chk_support_status CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED')),
    CONSTRAINT chk_support_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT'))
);

CREATE INDEX idx_support_order_id ON support_interactions (order_id) WHERE order_id IS NOT NULL;
CREATE INDEX idx_support_customer_id ON support_interactions (customer_id) WHERE customer_id IS NOT NULL;
CREATE INDEX idx_support_status_priority ON support_interactions (status, priority, created_at DESC);
CREATE INDEX idx_support_assigned_agent ON support_interactions (assigned_agent_user_id)
    WHERE assigned_agent_user_id IS NOT NULL;
