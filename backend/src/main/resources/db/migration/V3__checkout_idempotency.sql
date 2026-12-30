-- Checkout replay records are written only after the order exists, in the
-- same transaction as the order, payment, inventory, and cart changes.
CREATE TABLE checkout_idempotency (
    id                  BIGINT NOT NULL AUTO_INCREMENT,
    customer_id         BIGINT NOT NULL,
    idempotency_key     VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_id            BIGINT NOT NULL,
    created_at          DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_checkout_idem_customer_key (customer_id, idempotency_key),
    UNIQUE KEY uk_checkout_idem_order (order_id),
    CONSTRAINT fk_checkout_idem_customer
        FOREIGN KEY (customer_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_checkout_idem_order
        FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
