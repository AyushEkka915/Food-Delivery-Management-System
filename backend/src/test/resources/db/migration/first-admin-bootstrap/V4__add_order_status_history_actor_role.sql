ALTER TABLE order_status_history
    ADD COLUMN actor_role VARCHAR(32) NULL AFTER changed_by_user;
