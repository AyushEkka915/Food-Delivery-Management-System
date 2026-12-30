package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DeliveryAssignmentMigrationContractTest {
    @Test
    void v5ContainsRequiredAttemptPoolAndReferentialIntegrityDdl() throws IOException {
        String migration;
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "db/migration/V5__hybrid_delivery_assignment_pool.sql")) {
            if (stream == null) {
                throw new AssertionError("V5 migration resource is missing");
            }
            migration = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        for (String expected : new String[]{
                "ADD COLUMN attempt_no INT NOT NULL DEFAULT 1",
                "ADD COLUMN assignment_source VARCHAR(16) NULL",
                "ADD COLUMN response_deadline_at DATETIME(6) NULL",
                "ADD COLUMN timed_out_at DATETIME(6) NULL",
                "ADD COLUMN decline_reason VARCHAR(255) NULL",
                "GENERATED ALWAYS AS (",
                "CASE WHEN status IN ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') THEN order_id ELSE NULL END",
                "CASE WHEN status IN ('ASSIGNED', 'ACCEPTED', 'PICKED_UP') THEN partner_id ELSE NULL END",
                "uk_delivery_assignments_active_order",
                "uk_delivery_assignments_active_partner",
                "uk_delivery_assignments_order_attempt",
                "uk_delivery_assignments_id_order",
                "DROP INDEX uk_delivery_assignments_order",
                "ADD COLUMN location_updated_at DATETIME(6) NULL",
                "CREATE TABLE delivery_order_pool",
                "CASE WHEN status = 'OPEN' THEN order_id ELSE NULL END",
                "uk_delivery_order_pool_open_order",
                "FOREIGN KEY (claimed_assignment_id, order_id)",
                "REFERENCES delivery_assignments (id, order_id) ON DELETE RESTRICT"
        }) {
            assertTrue(migration.contains(expected), "V5 migration is missing: " + expected);
        }
        int legacyDrop = migration.indexOf("DROP INDEX uk_delivery_assignments_order");
        assertTrue(legacyDrop > migration.indexOf("CREATE TABLE delivery_order_pool"),
                "The legacy key must remain until pool table creation has completed");
        for (String finalPrerequisite : new String[]{
                "uk_delivery_assignments_active_order",
                "uk_delivery_assignments_active_partner",
                "uk_delivery_assignments_order_attempt",
                "uk_delivery_assignments_id_order",
                "ADD COLUMN location_updated_at DATETIME(6) NULL",
                "uk_delivery_order_pool_order_release",
                "uk_delivery_order_pool_open_order",
                "idx_delivery_order_pool_open_page",
                "idx_delivery_order_pool_expiry",
                "idx_delivery_order_pool_claim_assignment",
                "fk_delivery_order_pool_order",
                "fk_delivery_order_pool_claim_assignment_order"
        }) {
            assertTrue(migration.indexOf(finalPrerequisite) < legacyDrop,
                    finalPrerequisite + " must be installed before removal of the legacy unique key");
        }
        assertTrue(migration.substring(legacyDrop).trim().endsWith("DROP INDEX uk_delivery_assignments_order;"),
                "Removing the legacy key must be V5's final DDL operation");
    }
}
