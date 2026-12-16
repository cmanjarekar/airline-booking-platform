CREATE TABLE payments (
    id              uuid PRIMARY KEY,
    order_reference varchar(20) NOT NULL,
    kind            varchar(10) NOT NULL CHECK (kind IN ('CHARGE', 'REFUND')),
    amount_minor    bigint      NOT NULL CHECK (amount_minor > 0),
    currency        char(3)     NOT NULL,
    outcome         varchar(12) NOT NULL CHECK (outcome IN ('AUTHORISED', 'DECLINED', 'REFUNDED')),
    created_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payments_order ON payments (order_reference);
