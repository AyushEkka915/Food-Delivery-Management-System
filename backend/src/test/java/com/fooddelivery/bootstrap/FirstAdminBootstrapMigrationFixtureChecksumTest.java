package com.fooddelivery.bootstrap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class FirstAdminBootstrapMigrationFixtureChecksumTest {
    private static final String MAIN_LOCATION = "db/migration/";
    private static final String TEST_LOCATION = "db/migration/first-admin-bootstrap/";
    private static final String ADMIN_BOOTSTRAP_LOCATION = "db/migration/admin-bootstrap/";
    private static final String SEEDLESS_INSTALL_LOCATION = "db/migration/seedless-install/";
    private static final String[] COPIED_MIGRATIONS = {
        "V1__schema.sql",
        "V3__checkout_idempotency.sql",
        "V4__add_order_status_history_actor_role.sql",
        "V5__hybrid_delivery_assignment_pool.sql",
        "V6__delivery_failure_recovery_persistence.sql"
    };

    @Test
    void copiedSchemaMigrationsAreByteForByteIdenticalToProductionSources() throws Exception {
        for (String migration : COPIED_MIGRATIONS) {
            byte[] original = resource(MAIN_LOCATION + migration);
            byte[] fixture = resource(TEST_LOCATION + migration);
            byte[] adminFixture = resource(ADMIN_BOOTSTRAP_LOCATION + migration);
            byte[] permanentFixture = resource(SEEDLESS_INSTALL_LOCATION + migration);
            assertEquals(sha256(original), sha256(fixture), migration + " checksum differs from its source");
            assertEquals(sha256(original), sha256(adminFixture), migration + " admin bootstrap checksum differs from its source");
            assertEquals(sha256(original), sha256(permanentFixture), migration + " seedless install checksum differs from its source");
            assertArrayEquals(original, fixture, migration + " must remain an unchanged copy");
            assertArrayEquals(original, adminFixture, migration + " admin bootstrap copy must remain unchanged");
            assertArrayEquals(original, permanentFixture, migration + " seedless install copy must remain unchanged");
        }
    }

    @Test
    void replacementV2SeedsOnlyTheCompleteRoleCatalog() throws Exception {
        String sql = new String(resource(TEST_LOCATION + "V2__seed_reference_roles_only.sql"),
                java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
        assertEquals("INSERT INTO roles (name) VALUES ('CUSTOMER'), ('RESTAURANT'), ('DELIVERY_PARTNER'), ('ADMIN');", sql);

        String adminSql = new String(resource(ADMIN_BOOTSTRAP_LOCATION + "V2__seed_reference_roles_only.sql"),
                java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
        assertEquals(sql, adminSql, "The production bootstrap V2 must seed roles only");

        String permanentSql = new String(resource(SEEDLESS_INSTALL_LOCATION + "V2__seed_reference_roles_only.sql"),
                java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
        assertEquals(sql, permanentSql, "The permanent seedless lineage must keep the same V2 checksum");
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream stream = Thread.currentThread().getContextClassLoader().getResourceAsStream(name)) {
            assertNotNull(stream, "Missing migration resource: " + name);
            return stream.readAllBytes();
        }
    }

    private static String sha256(byte[] value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
    }
}
