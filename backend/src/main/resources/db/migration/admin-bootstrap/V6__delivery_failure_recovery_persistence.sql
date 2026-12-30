-- Batch 7.1.3: delivery failure and recovery persistence foundation.
-- All workflow timestamps are supplied explicitly by the application as UTC
-- DATETIME(6) values. This migration intentionally performs no historical
-- backfill and adds no status/classification CHECK constraints.

CREATE TABLE delivery_failures (
    id                    BIGINT NOT NULL AUTO_INCREMENT,
    order_id              BIGINT NOT NULL,
    assignment_id         BIGINT NOT NULL,
    failure_reason        VARCHAR(255) NOT NULL,
    failure_classification VARCHAR(32) NOT NULL,
    operational_note      VARCHAR(2000) NULL,
    reported_by_user_id   BIGINT NULL,
    actor_role            VARCHAR(32) NOT NULL,
    failed_at             DATETIME(6) NOT NULL,
    created_at            DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_delivery_failures_order (order_id),
    UNIQUE KEY uk_delivery_failures_assignment (assignment_id),
    UNIQUE KEY uk_delivery_failures_id_order (id, order_id),
    KEY idx_delivery_failures_reporter_time (reported_by_user_id, failed_at),
    CONSTRAINT fk_delivery_failures_order
        FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_delivery_failures_assignment_order
        FOREIGN KEY (assignment_id, order_id)
        REFERENCES delivery_assignments (id, order_id) ON DELETE RESTRICT,
    CONSTRAINT fk_delivery_failures_reporter
        FOREIGN KEY (reported_by_user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE delivery_contact_attempts (
    id                  BIGINT NOT NULL AUTO_INCREMENT,
    delivery_failure_id BIGINT NOT NULL,
    actor_user_id       BIGINT NULL,
    actor_role          VARCHAR(32) NOT NULL,
    attempted_at        DATETIME(6) NOT NULL,
    contact_method      VARCHAR(24) NOT NULL,
    outcome             VARCHAR(32) NOT NULL,
    note                VARCHAR(1000) NULL,
    created_at          DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_delivery_contact_attempts_failure_time (delivery_failure_id, attempted_at, id),
    KEY idx_delivery_contact_attempts_actor_time (actor_user_id, attempted_at),
    CONSTRAINT fk_delivery_contact_attempts_failure
        FOREIGN KEY (delivery_failure_id) REFERENCES delivery_failures (id) ON DELETE RESTRICT,
    CONSTRAINT fk_delivery_contact_attempts_actor
        FOREIGN KEY (actor_user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE recovery_cases (
    id                  BIGINT NOT NULL AUTO_INCREMENT,
    original_order_id   BIGINT NOT NULL,
    delivery_failure_id BIGINT NOT NULL,
    status              VARCHAR(32) NOT NULL,
    request_deadline_at DATETIME(6) NOT NULL,
    requested_at        DATETIME(6) NULL,
    review_target_at    DATETIME(6) NULL,
    last_decision_at    DATETIME(6) NULL,
    created_at          DATETIME(6) NOT NULL,
    updated_at          DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_recovery_cases_original_order (original_order_id),
    UNIQUE KEY uk_recovery_cases_failure (delivery_failure_id),
    KEY idx_recovery_cases_status_review (status, review_target_at, id),
    KEY idx_recovery_cases_status_deadline (status, request_deadline_at, id),
    CONSTRAINT fk_recovery_cases_order
        FOREIGN KEY (original_order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_recovery_cases_failure_order
        FOREIGN KEY (delivery_failure_id, original_order_id)
        REFERENCES delivery_failures (id, order_id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE recovery_case_events (
    id               BIGINT NOT NULL AUTO_INCREMENT,
    recovery_case_id BIGINT NOT NULL,
    event_type       VARCHAR(48) NOT NULL,
    actor_user_id    BIGINT NULL,
    actor_role       VARCHAR(32) NOT NULL,
    reason           VARCHAR(2000) NULL,
    metadata_json    JSON NULL,
    occurred_at      DATETIME(6) NOT NULL,
    created_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_recovery_case_events_case_time (recovery_case_id, occurred_at, id),
    KEY idx_recovery_case_events_actor_time (actor_user_id, occurred_at),
    CONSTRAINT fk_recovery_case_events_case
        FOREIGN KEY (recovery_case_id) REFERENCES recovery_cases (id) ON DELETE RESTRICT,
    CONSTRAINT fk_recovery_case_events_actor
        FOREIGN KEY (actor_user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE in_app_notifications (
    id                    BIGINT NOT NULL AUTO_INCREMENT,
    recipient_user_id     BIGINT NOT NULL,
    recovery_case_event_id BIGINT NOT NULL,
    notification_type     VARCHAR(48) NOT NULL,
    title                 VARCHAR(120) NOT NULL,
    body                  VARCHAR(1000) NOT NULL,
    payload_json          JSON NULL,
    status                VARCHAR(16) NOT NULL,
    read_at               DATETIME(6) NULL,
    created_at            DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_in_app_notifications_event_recipient (recovery_case_event_id, recipient_user_id),
    KEY idx_in_app_notifications_recipient_status_created (recipient_user_id, status, created_at, id),
    CONSTRAINT fk_in_app_notifications_recipient
        FOREIGN KEY (recipient_user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_in_app_notifications_event
        FOREIGN KEY (recovery_case_event_id) REFERENCES recovery_case_events (id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
