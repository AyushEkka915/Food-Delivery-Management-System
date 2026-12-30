-- Preserve legacy assignment rows. Their source and deadline remain unknown.
-- The one-statement ALTER is deliberately atomic on MySQL 8/InnoDB: if the new
-- active-partner unique key detects conflicting existing data, no part of this
-- ALTER is applied and the old unique order key remains in place.
ALTER TABLE delivery_assignments
    ADD COLUMN attempt_no INT NOT NULL DEFAULT 1 AFTER partner_id,
    ADD COLUMN assignment_source VARCHAR(16) NULL AFTER attempt_no,
    ADD COLUMN response_deadline_at DATETIME(6) NULL AFTER assigned_at,
    ADD COLUMN timed_out_at DATETIME(6) NULL AFTER declined_at,
    ADD COLUMN decline_reason VARCHAR(255) NULL AFTER timed_out_at,
    ADD COLUMN active_order_id BIGINT
        GENERATED ALWAYS AS (
            CASE WHEN status IN ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') THEN order_id ELSE NULL END
        ) STORED,
    ADD COLUMN active_partner_id BIGINT
        GENERATED ALWAYS AS (
            CASE WHEN status IN ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') THEN partner_id ELSE NULL END
        ) STORED,
    ADD UNIQUE KEY uk_delivery_assignments_order_attempt (order_id, attempt_no),
    ADD UNIQUE KEY uk_delivery_assignments_active_order (active_order_id),
    ADD UNIQUE KEY uk_delivery_assignments_active_partner (active_partner_id),
    ADD UNIQUE KEY uk_delivery_assignments_id_order (id, order_id),
    ADD KEY idx_delivery_assignments_order_history (order_id, attempt_no, id),
    ADD KEY idx_delivery_assignments_timeout (status, response_deadline_at, id);

ALTER TABLE delivery_partners
    ADD COLUMN location_updated_at DATETIME(6) NULL AFTER current_location_id;

CREATE TABLE delivery_order_pool (
    id                       BIGINT NOT NULL AUTO_INCREMENT,
    order_id                 BIGINT NOT NULL,
    release_no               INT NOT NULL,
    status                   VARCHAR(16) NOT NULL,
    released_at              DATETIME(6) NOT NULL,
    expires_at               DATETIME(6) NOT NULL,
    radius_km                DECIMAL(4,2) NOT NULL,
    restaurant_latitude      DECIMAL(9,6) NOT NULL,
    restaurant_longitude     DECIMAL(9,6) NOT NULL,
    claimed_at               DATETIME(6) NULL,
    claimed_assignment_id    BIGINT NULL,
    closed_at                DATETIME(6) NULL,
    open_order_id BIGINT
        GENERATED ALWAYS AS (CASE WHEN status = 'OPEN' THEN order_id ELSE NULL END) STORED,
    created_at               DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at               DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                                      ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_delivery_order_pool_order_release (order_id, release_no),
    UNIQUE KEY uk_delivery_order_pool_open_order (open_order_id),
    KEY idx_delivery_order_pool_open_page (status, released_at, id),
    KEY idx_delivery_order_pool_expiry (status, expires_at, id),
    KEY idx_delivery_order_pool_claim_assignment (claimed_assignment_id, order_id),
    CONSTRAINT fk_delivery_order_pool_order
        FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_delivery_order_pool_claim_assignment_order
        FOREIGN KEY (claimed_assignment_id, order_id)
        REFERENCES delivery_assignments (id, order_id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- No CHECK constraints are used here: the repository does not pin a minimum
-- MySQL 8.0 patch level. Application validation enforces statuses, radius,
-- release numbers, coordinates, and timestamp consistency.

-- This is intentionally the final migration operation. Until all replacement
-- constraints and pool DDL exist, the legacy single-assignment key remains in place.
ALTER TABLE delivery_assignments
    DROP INDEX uk_delivery_assignments_order;
