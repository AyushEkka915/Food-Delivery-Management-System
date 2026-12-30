package com.fooddelivery.bootstrap;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.mock.env.MockEnvironment;

class AdminBootstrapEnvironmentPostProcessorTest {
    private static final String TARGET_URL = "jdbc:mysql://127.0.0.1:3307/food_delivery_admin_sandbox?useSSL=false";
    private static final String[] BOOTSTRAP_ONLY = {"admin-bootstrap"};
    private static final String SEEDLESS_LOCATION = "classpath:db/migration/seedless-install";

    @Test
    void acceptsAdminBootstrapAloneWhenEffectiveUrlsMatchApproval() {
        assertDoesNotThrow(() -> validate(validConfiguration(), BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL));
    }

    @Test
    void acceptsLegacyMealoraVariablesWhenMealistaVariablesAreAbsent() {
        Map<String, String> legacyOnly = validConfiguration();
        for (String mealistaName : new java.util.ArrayList<>(legacyOnly.keySet())) {
            String value = legacyOnly.remove(mealistaName);
            legacyOnly.put(mealistaName.replaceFirst("^MEALISTA_", "MEALORA_"), value);
        }

        assertDoesNotThrow(() -> validate(legacyOnly, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL));
    }

    @Test
    void rejectsConflictingNewAndLegacyValuesWithoutShowingEitherValue() {
        Map<String, String> conflicting = validConfiguration();
        conflicting.put("MEALORA_ADMIN_BOOTSTRAP_DB_PASSWORD", "different-test-placeholder");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> validate(conflicting, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL));

        assertTrue(error.getMessage().contains("MEALISTA_ADMIN_BOOTSTRAP_DB_PASSWORD"));
        assertTrue(!error.getMessage().contains("test-only-placeholder"));
        assertTrue(!error.getMessage().contains("different-test-placeholder"));
    }

    @Test
    void rejectsAdminBootstrapCombinedWithDev() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "dev"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void rejectsAdminBootstrapCombinedWithProd() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "prod"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void rejectsAnyAdditionalProfile() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "some-other-profile"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void validatesResolvedPropertySourceValuesAfterOverridesAreApplied() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("admin-bootstrap");
        environment.setProperty("spring.datasource.url", TARGET_URL);
        environment.setProperty("spring.flyway.url", TARGET_URL);
        environment.setProperty("spring.flyway.locations", SEEDLESS_LOCATION);
        assertDoesNotThrow(() -> AdminBootstrapEnvironmentPostProcessor.validateEnvironment(
                environment, validConfiguration()));

        environment.setProperty("spring.datasource.url", "jdbc:mysql://127.0.0.1/food_delivery");
        assertThrows(IllegalStateException.class, () -> AdminBootstrapEnvironmentPostProcessor.validateEnvironment(
                environment, validConfiguration()));
    }

    @Test
    void rejectsApplicationDatasourceUrlMismatch() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(), BOOTSTRAP_ONLY,
                "jdbc:mysql://127.0.0.1:3307/other_database", TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void rejectsFlywayDatasourceUrlMismatch() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(), BOOTSTRAP_ONLY,
                TARGET_URL, "jdbc:mysql://127.0.0.1:3307/other_database", SEEDLESS_LOCATION));
    }

    @Test
    void rejectsMissingEffectiveDatasourceSettings() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(), BOOTSTRAP_ONLY, null, TARGET_URL, SEEDLESS_LOCATION));
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(), BOOTSTRAP_ONLY, TARGET_URL, " ", SEEDLESS_LOCATION));
    }

    @Test
    void rejectsMissingOptInOrApprovalValues() {
        Map<String, String> missingOptIn = validConfiguration();
        missingOptIn.remove("MEALISTA_ADMIN_BOOTSTRAP_ENABLED");
        assertThrows(IllegalStateException.class,
                () -> validate(missingOptIn, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));

        Map<String, String> missingUrl = validConfiguration();
        missingUrl.remove("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL");
        assertThrows(IllegalStateException.class,
                () -> validate(missingUrl, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));

        Map<String, String> missingName = validConfiguration();
        missingName.remove("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME");
        assertThrows(IllegalStateException.class,
                () -> validate(missingName, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));

        Map<String, String> mismatch = validConfiguration();
        mismatch.put("MEALISTA_ADMIN_BOOTSTRAP_DB_URL", "jdbc:mysql://127.0.0.1:3307/other_database");
        assertThrows(IllegalStateException.class,
                () -> validate(mismatch, BOOTSTRAP_ONLY, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void continuesToRejectProtectedDatabaseTargets() {
        for (String database : new String[] {"food_delivery", "food_delivery_demo", "food_delivery_test"}) {
            String url = "jdbc:mysql://127.0.0.1:3307/" + database;
            Map<String, String> values = validConfiguration();
            values.put("MEALISTA_ADMIN_BOOTSTRAP_DB_URL", url);
            values.put("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL", url);
            values.put("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME", database);
            assertThrows(IllegalStateException.class, () -> validate(values, BOOTSTRAP_ONLY, url, url, SEEDLESS_LOCATION));
        }
    }

    @Test
    void rejectsCredentialsEmbeddedInTheJdbcUrl() {
        for (String url : new String[] {
                "jdbc:mysql://operator:placeholder@127.0.0.1:3307/food_delivery_admin_sandbox",
                "jdbc:mysql://127.0.0.1:3307/food_delivery_admin_sandbox?trustCertificateKeyStorePassword=placeholder"
        }) {
            Map<String, String> values = validConfiguration();
            values.put("MEALISTA_ADMIN_BOOTSTRAP_DB_URL", url);
            values.put("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL", url);
            assertThrows(IllegalStateException.class, () -> validate(values, BOOTSTRAP_ONLY, url, url, SEEDLESS_LOCATION));
        }
    }

    @Test
    void environmentPostProcessorValidatesBeforeDatasourceBeansCanBeCreated() {
        assertEquals(Ordered.LOWEST_PRECEDENCE, new AdminBootstrapEnvironmentPostProcessor().getOrder());
        // EnvironmentPostProcessors run during environment preparation, before application-context refresh.
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "dev"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void adminBootstrapCannotCombineWithFreshOrSeedlessInstallProfiles() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "fresh-install"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(),
                new String[] {"admin-bootstrap", "seedless-install"}, TARGET_URL, TARGET_URL, SEEDLESS_LOCATION));
    }

    @Test
    void rejectsBootstrapOptInDuringNormalSeedlessStartup() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("seedless-install", "prod", "seedless-migrations");
        environment.setProperty("spring.datasource.url", TARGET_URL);
        environment.setProperty("spring.flyway.url", TARGET_URL);
        environment.setProperty("spring.flyway.locations", SEEDLESS_LOCATION);
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "true");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, Map.of()));

        assertTrue(error.getMessage().contains("exclusive admin-bootstrap profile"));
    }

    @Test
    void bootstrapRejectsAnyMigrationLocationOtherThanThePermanentSeedlessLocation() {
        assertThrows(IllegalStateException.class, () -> validate(validConfiguration(), BOOTSTRAP_ONLY,
                TARGET_URL, TARGET_URL, "classpath:db/migration"));
    }

    @Test
    void bootstrapProfileRegistersEarlyGuardAndUsesOnlyExplicitSeedlessDatasourceSettings() throws Exception {
        assertTrue(factoryResourcesContain(AdminBootstrapEnvironmentPostProcessor.class.getName()));

        String profile = resource("application-admin-bootstrap.yml");
        assertTrue(profile.contains("url: ${MEALISTA_ADMIN_BOOTSTRAP_DB_URL:${MEALORA_ADMIN_BOOTSTRAP_DB_URL:}}"));
        assertTrue(profile.contains("locations: classpath:db/migration/seedless-install"));
        assertTrue(profile.contains("web-application-type: none"));
    }

    private static void validate(Map<String, String> values, String[] profiles,
            String applicationUrl, String flywayUrl) {
        validate(values, profiles, applicationUrl, flywayUrl, SEEDLESS_LOCATION);
    }

    private static void validate(Map<String, String> values, String[] profiles,
            String applicationUrl, String flywayUrl, String location) {
        AdminBootstrapEnvironmentPostProcessor.validate(values, profiles, applicationUrl, flywayUrl, location);
    }

    private static Map<String, String> validConfiguration() {
        Map<String, String> values = new HashMap<>();
        values.put("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "true");
        values.put("MEALISTA_ADMIN_BOOTSTRAP_DB_URL", TARGET_URL);
        values.put("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL", TARGET_URL);
        values.put("MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME", "food_delivery_admin_sandbox");
        values.put("MEALISTA_ADMIN_BOOTSTRAP_DB_USERNAME", "application-user");
        values.put("MEALISTA_ADMIN_BOOTSTRAP_DB_PASSWORD", "test-only-placeholder");
        values.put("MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_USERNAME", "migration-user");
        values.put("MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_PASSWORD", "test-only-placeholder");
        values.put("MEALISTA_ADMIN_NAME", "Bootstrap Test Admin");
        values.put("MEALISTA_ADMIN_EMAIL", "bootstrap@example.test");
        values.put("MEALISTA_ADMIN_PHONE", "+15555550111");
        values.put("MEALISTA_ADMIN_PASSWORD", "test-only-placeholder");
        return values;
    }

    private static String resource(String name) throws Exception {
        try (InputStream stream = Thread.currentThread().getContextClassLoader().getResourceAsStream(name)) {
            if (stream == null) throw new AssertionError("Missing bootstrap resource: " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean factoryResourcesContain(String expected) throws Exception {
        Enumeration<java.net.URL> resources = Thread.currentThread().getContextClassLoader()
                .getResources("META-INF/spring.factories");
        while (resources.hasMoreElements()) {
            try (InputStream stream = resources.nextElement().openStream()) {
                String content = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                if (content.contains(expected)) return true;
            }
        }
        return false;
    }
}
