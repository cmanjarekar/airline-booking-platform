CREATE TABLE orders (
    id                   uuid PRIMARY KEY,
    reference            varchar(6)   NOT NULL UNIQUE,
    idempotency_key      varchar(64)  NOT NULL UNIQUE,
    request_hash         varchar(64)  NOT NULL,
    state                varchar(30)  NOT NULL,
    itinerary            text         NOT NULL,   -- the offer as it was sold, as JSON
    passengers           text         NOT NULL,
    payment_token        varchar(100) NOT NULL,
    paid_minor           bigint       NOT NULL DEFAULT 0 CHECK (paid_minor >= 0),
    pnr                  varchar(10),
    ticket_numbers       text         NOT NULL DEFAULT '[]',
    message              varchar(300),
    -- Each booking made at the GDS gets its own number, so a change never disturbs the booking it replaces.
    booking_number       int          NOT NULL DEFAULT 1,
    latest_attempt       int          NOT NULL DEFAULT 1,
    -- Only set while something is in progress
    pending_itinerary    text,
    pending_payment_id   uuid,
    pending_amount_minor bigint       NOT NULL DEFAULT 0,
    created_at           timestamptz  NOT NULL DEFAULT now(),
    updated_at           timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE order_history (
    id         bigserial PRIMARY KEY,
    order_id   uuid         NOT NULL REFERENCES orders (id),
    state      varchar(30)  NOT NULL,
    detail     varchar(300) NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX order_history_order ON order_history (order_id, id);

-- Calls that still have to be made to the GDS. They are retried until they succeed or stop making sense.
CREATE TABLE gds_tasks (
    id              bigserial PRIMARY KEY,
    order_id        uuid        NOT NULL REFERENCES orders (id),
    kind            varchar(10) NOT NULL CHECK (kind IN ('BOOK', 'RELEASE')),
    gds_reference   varchar(20) NOT NULL,
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    created_at      timestamptz NOT NULL DEFAULT now(),
    traceparent     varchar(60)
);
CREATE INDEX gds_tasks_due ON gds_tasks (next_attempt_at);

CREATE TABLE outbox_events (
    id          bigserial PRIMARY KEY,
    topic       varchar(100) NOT NULL,
    message_key varchar(100) NOT NULL,
    payload     text         NOT NULL,
    traceparent varchar(60),
    created_at  timestamptz  NOT NULL DEFAULT now()
);
