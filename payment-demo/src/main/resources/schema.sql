-- H2 writes commits to the file up to 500 ms late by default, so a crash could lose a payment
-- that was already sent. Write every commit before it returns.
SET WRITE_DELAY 0;

CREATE TABLE IF NOT EXISTS payment_transaction (
    id VARCHAR(36) PRIMARY KEY,
    order_id VARCHAR(64) NOT NULL UNIQUE,
    amount BIGINT NOT NULL CHECK (amount > 0),
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(32) NOT NULL,
    platform_transaction_id VARCHAR(128),
    refund_transaction_id VARCHAR(128),
    result_code VARCHAR(64),
    operator_name VARCHAR(64) NOT NULL,
    refund_operator VARCHAR(64),
    mode VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS payment_pending_idx ON payment_transaction(status, updated_at);

CREATE TABLE IF NOT EXISTS online_order (
    id VARCHAR(20) PRIMARY KEY,
    merchant_id VARCHAR(10) NOT NULL,
    amount BIGINT NOT NULL CHECK (amount > 0),
    method VARCHAR(8) NOT NULL,
    status VARCHAR(16) NOT NULL,
    trade_id VARCHAR(20),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
