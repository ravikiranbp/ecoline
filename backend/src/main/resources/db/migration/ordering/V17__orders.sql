CREATE SEQUENCE order_number_sequence;

CREATE TABLE orders (
    id uuid PRIMARY KEY,
    order_number varchar(40) NOT NULL UNIQUE,
    cart_id uuid NOT NULL UNIQUE REFERENCES carts(id),
    assigned_user_id uuid REFERENCES users(id),
    order_type varchar(20) NOT NULL CHECK (order_type = 'RETAIL'),
    order_status varchar(30) NOT NULL CHECK
        (order_status IN ('AWAITING_PAYMENT_LINK', 'PAYMENT_LINK_SENT', 'ORDER_CONFIRMED', 'CANCELLED')),
    customer_name varchar(200) NOT NULL CHECK (length(trim(customer_name)) > 0),
    customer_phone varchar(30) NOT NULL CHECK (length(trim(customer_phone)) > 0),
    customer_email varchar(254),
    address text NOT NULL CHECK (length(trim(address)) > 0 AND length(address) <= 2000),
    notes text NOT NULL DEFAULT '' CHECK (length(notes) <= 2000),
    whatsapp_consent_at timestamptz NOT NULL,
    currency char(3) NOT NULL DEFAULT 'KWD' CHECK (currency = 'KWD'),
    subtotal numeric(12,3) NOT NULL CHECK (subtotal >= 0),
    total numeric(12,3) NOT NULL CHECK (total = subtotal),
    payment_link_url varchar(2048),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    confirmed_at timestamptz,
    cancelled_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK ((order_status = 'ORDER_CONFIRMED') = (confirmed_at IS NOT NULL)),
    CHECK ((order_status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);

CREATE INDEX idx_orders_status_created ON orders (order_status, created_at DESC, id DESC);
CREATE INDEX idx_orders_assigned ON orders (assigned_user_id, created_at DESC, id DESC);

CREATE TABLE order_items (
    id uuid PRIMARY KEY,
    order_id uuid NOT NULL REFERENCES orders(id),
    product_id uuid NOT NULL REFERENCES products(id),
    sku_snapshot varchar(100) NOT NULL,
    name_snapshot varchar(300) NOT NULL,
    quantity bigint NOT NULL CHECK (quantity > 0),
    unit_price numeric(12,3) NOT NULL CHECK (unit_price >= 0),
    line_total numeric(12,3) NOT NULL CHECK (line_total = unit_price * quantity),
    UNIQUE (order_id, product_id)
);

CREATE FUNCTION reject_order_item_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'order items are immutable';
END;
$$;
CREATE TRIGGER order_items_immutable BEFORE UPDATE OR DELETE OR TRUNCATE ON order_items
    FOR EACH STATEMENT EXECUTE FUNCTION reject_order_item_mutation();

CREATE TABLE checkout_requests (
    cart_id uuid NOT NULL REFERENCES carts(id),
    idempotency_key uuid NOT NULL,
    request_hash bytea NOT NULL CHECK (octet_length(request_hash) = 32),
    order_id uuid NOT NULL REFERENCES orders(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (cart_id, idempotency_key)
);

CREATE TABLE notification_outbox (
    id uuid PRIMARY KEY,
    order_id uuid NOT NULL REFERENCES orders(id),
    recipient_kind varchar(20) NOT NULL CHECK (recipient_kind IN ('CUSTOMER', 'STAFF')),
    destination_config_ref varchar(100),
    customer_phone varchar(30),
    event_type varchar(50) NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    deduplication_key varchar(200) NOT NULL UNIQUE,
    sync_status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK
        (sync_status IN ('PENDING', 'IN_PROGRESS', 'RETRY', 'DELIVERED', 'DEAD_LETTER', 'UNCERTAIN')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_retry_at timestamptz,
    lease_owner varchar(200),
    lease_until timestamptz,
    provider_message_id varchar(200),
    last_error text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((recipient_kind = 'CUSTOMER' AND customer_phone IS NOT NULL AND destination_config_ref IS NULL)
        OR (recipient_kind = 'STAFF' AND customer_phone IS NULL AND destination_config_ref IS NOT NULL))
);
CREATE INDEX idx_notification_outbox_retry ON notification_outbox (sync_status, next_retry_at);
