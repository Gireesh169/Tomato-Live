-- Phase 3 (V10): Restaurant menu items for server-side order pricing (never trust client totals).

CREATE TABLE menu_items (
    id UUID PRIMARY KEY,
    restaurant_id UUID NOT NULL,
    name VARCHAR(200) NOT NULL,
    description TEXT,
    price NUMERIC(12, 2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'INR',
    available BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_menu_items_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id) ON DELETE CASCADE,
    CONSTRAINT chk_menu_items_price_non_negative CHECK (price >= 0),
    CONSTRAINT chk_menu_items_currency CHECK (currency ~ '^[A-Z]{3}$')
);

CREATE INDEX idx_menu_items_restaurant_available ON menu_items (restaurant_id, available);
