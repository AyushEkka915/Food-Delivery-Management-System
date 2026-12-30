package com.fooddelivery.bootstrap;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MigrationInstallationProfileTest {
    @Test
    void namedProfileGroupsSelectSeparateStandardAndSeedlessLocations() throws Exception {
        String base = resource("application.yml");
        String standard = resource("application-standard-migrations.yml");
        String seedless = resource("application-seedless-migrations.yml");
        String bootstrap = resource("application-admin-bootstrap.yml");

        assertTrue(base.contains("fresh-install:"));
        assertTrue(base.contains("- standard-migrations"));
        assertTrue(base.contains("seedless-install:"));
        assertTrue(base.contains("- seedless-migrations"));
        assertTrue(base.contains("locations: classpath:db/migration"));
        assertTrue(standard.contains("locations: classpath:db/migration"));
        assertTrue(seedless.contains("locations: classpath:db/migration/seedless-install"));
        assertTrue(bootstrap.contains("locations: classpath:db/migration/seedless-install"));
        assertTrue(seedless.contains("url: ${DB_URL}"));
        assertFalse(seedless.contains("MEALISTA_ADMIN_BOOTSTRAP_"));
        assertNotEquals(sha256(resource("db/migration/V2__seed.sql")),
                sha256(resource("db/migration/seedless-install/V2__seed_reference_roles_only.sql")),
                "The two install paths must retain distinct V2 histories");
    }

    @Test
    void freshInstallAloneResolvesToTheStandardMigrationLocation() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("fresh-install", "prod", "standard-migrations");
        environment.setProperty("spring.flyway.locations", "classpath:db/migration");

        assertDoesNotThrow(() ->
                AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, java.util.Map.of()));
    }

    @Test
    void seedlessInstallAloneResolvesToTheSeedlessLocationWithoutBootstrapVariables() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("seedless-install", "prod", "seedless-migrations");
        environment.setProperty("spring.datasource.url", "jdbc:mysql://localhost:3306/food_delivery_admin_sandbox");
        environment.setProperty("spring.flyway.url", "jdbc:mysql://localhost:3306/food_delivery_admin_sandbox");
        environment.setProperty("spring.flyway.locations", "classpath:db/migration/seedless-install");

        assertDoesNotThrow(() ->
                AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, java.util.Map.of()));
    }

    @Test
    void seedlessDemoProfileKeepsSeedlessDatasourceAndMigrationLineage() throws Exception {
        String base = resource("application.yml");
        String demoCheckout = resource("application-seedless-demo-checkout.yml");
        assertTrue(base.contains("seedless-demo:"));
        assertTrue(base.contains("- seedless-migrations"));
        assertTrue(base.contains("- seedless-demo-checkout"));
        assertFalse(demoCheckout.contains("datasource:"));
        assertFalse(demoCheckout.contains("flyway:"));
        assertTrue(demoCheckout.contains("enabled: true"));

        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("seedless-demo", "prod", "seedless-migrations", "seedless-demo-checkout");
        environment.setProperty("spring.datasource.url", "jdbc:mysql://localhost:3306/mealista_demo_sandbox");
        environment.setProperty("spring.flyway.url", "jdbc:mysql://localhost:3306/mealista_demo_sandbox");
        environment.setProperty("spring.flyway.locations", "classpath:db/migration/seedless-install");
        assertDoesNotThrow(() ->
                AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, java.util.Map.of()));
    }

    @Test
    void seedlessDemoRejectsDevOrStandardDemoProfileMixing() {
        for (String[] profiles : new String[][] {
                {"seedless-demo", "prod", "seedless-migrations", "seedless-demo-checkout", "dev"},
                {"seedless-demo", "prod", "seedless-migrations", "seedless-demo-checkout", "demo"}
        }) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profiles);
            assertThrows(IllegalStateException.class, () ->
                    AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, java.util.Map.of()));
        }
    }

    @Test
    void simultaneousFreshAndSeedlessLineagesAreRejected() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("fresh-install", "seedless-install", "prod",
                "standard-migrations", "seedless-migrations");
        environment.setProperty("spring.flyway.locations", "classpath:db/migration/seedless-install");

        assertThrows(IllegalStateException.class, () ->
                AdminBootstrapEnvironmentPostProcessor.validateEnvironment(environment, java.util.Map.of()));
    }

    private static String resource(String name) throws Exception {
        try (InputStream stream = Thread.currentThread().getContextClassLoader().getResourceAsStream(name)) {
            if (stream == null) throw new AssertionError("Missing configuration resource: " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String sha256(String source) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
    }
}
