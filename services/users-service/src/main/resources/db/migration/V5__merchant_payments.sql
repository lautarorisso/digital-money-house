-- Payments that a registered merchant (for now, the Mostrador store) charges to a wallet.
CREATE TABLE payments (
    id VARCHAR(36) NOT NULL,
    merchant_code VARCHAR(40) NOT NULL,
    external_reference VARCHAR(64) NOT NULL,
    description VARCHAR(255) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    status VARCHAR(20) NOT NULL,
    payer_account_id BIGINT DEFAULT NULL,
    return_url VARCHAR(500) DEFAULT NULL,
    order_url VARCHAR(500) DEFAULT NULL,
    created_at DATETIME(3) NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    paid_at DATETIME(3) DEFAULT NULL,
    refunded_at DATETIME(3) DEFAULT NULL,
    notify_attempts INT NOT NULL DEFAULT 0,
    next_notify_at DATETIME(3) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_payments_merchant_reference (merchant_code, external_reference),
    KEY idx_payments_payer (payer_account_id, created_at),
    KEY idx_payments_notify (next_notify_at),
    CONSTRAINT fk_payment_payer FOREIGN KEY (payer_account_id) REFERENCES accounts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE payment_items (
    payment_id VARCHAR(36) NOT NULL,
    item_index INT NOT NULL,
    title VARCHAR(255) NOT NULL,
    quantity INT NOT NULL,
    unit_price DECIMAL(12,2) NOT NULL,
    PRIMARY KEY (payment_id, item_index),
    CONSTRAINT fk_payment_item_payment FOREIGN KEY (payment_id) REFERENCES payments (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- The store's own wallet, where sales are credited. Nobody logs in with it: its owner_sub matches no Keycloak user,
-- so only the merchant API (client credentials) can read it.
INSERT INTO users (nombre, apellido, dni, email, telefono, keycloak_sub)
VALUES ('Mostrador', 'Tienda', 30000001, 'tienda@mostrador.local', NULL, 'merchant-mostrador');

INSERT INTO accounts (alias, cvu, user_id, balance, owner_sub)
SELECT 'mostrador.tienda.online', '0000003100000000000001', id, 0.00, 'merchant-mostrador'
FROM users WHERE email = 'tienda@mostrador.local';
