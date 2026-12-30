package com.fooddelivery.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fooddelivery.FoodDeliveryApplication;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.service.admin.FirstAdminBootstrapService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Opt-in only. It refuses every database name except food_delivery_admin_sandbox and requires
 * that schema to be empty before Flyway starts. The service test data is rolled back.
 */
class FirstAdminBootstrapMigrationIntegrationTest {
    private static final String DATABASE_NAME = "food_delivery_admin_sandbox";
    private static final String MIGRATION_LOCATION = "classpath:db/migration/first-admin-bootstrap";
    private static final String TEST_ADMIN_EMAIL = "bootstrap.integration@example.test";
    private static final String TEST_ADMIN_PHONE = "+15555550199";
    private static final String TEST_ADMIN_PASSWORD = "integration-only-password-42";
    private static final Set<String> REQUIRED_TABLES = Set.of(
            "roles", "users", "user_roles", "refresh_tokens", "locations", "road_edges", "addresses",
            "restaurants", "food_categories", "food_items", "cart_items", "orders", "order_items", "payments",
            "delivery_partners", "delivery_assignments", "order_status_history", "reviews", "coupons",
            "coupon_redemptions", "complaints", "audit_logs", "checkout_idempotency", "delivery_order_pool",
            "delivery_failures", "delivery_contact_attempts", "recovery_cases", "recovery_case_events",
            "in_app_notifications");

    @Test
    void seedlessFlywaySchemaSupportsFirstAdminCreationAndRejectsTheSecondAttempt() throws Exception {
        Assumptions.assumeTrue("true".equalsIgnoreCase(env("MEALISTA_BOOTSTRAP_TEST_ENABLED")),
                "Set MEALISTA_BOOTSTRAP_TEST_ENABLED=true only for the explicitly approved isolated sandbox run.");

        String url = requiredEnv("MEALISTA_BOOTSTRAP_TEST_DB_URL");
        assertTrue(url.matches("(?i)^jdbc:mysql://[^/@]+/" + DATABASE_NAME + "(?:\\?.*)?$"),
                "The integration database URL must target only food_delivery_admin_sandbox and contain no credentials.");
        String appUser = requiredEnv("MEALISTA_BOOTSTRAP_TEST_APP_USER");
        String appPassword = requiredEnv("MEALISTA_BOOTSTRAP_TEST_APP_PASSWORD");
        String flywayUser = requiredEnv("MEALISTA_BOOTSTRAP_TEST_FLYWAY_USER");
        String flywayPassword = requiredEnv("MEALISTA_BOOTSTRAP_TEST_FLYWAY_PASSWORD");
        String jwtSecret = requiredEnv("MEALISTA_BOOTSTRAP_TEST_JWT_SECRET");
        assertFreshEmptySchema(url, flywayUser, flywayPassword);

        Map<String, Object> overrides = new HashMap<>();
        overrides.put("spring.datasource.url", url);
        overrides.put("spring.datasource.username", appUser);
        overrides.put("spring.datasource.password", appPassword);
        overrides.put("spring.flyway.url", url);
        overrides.put("spring.flyway.user", flywayUser);
        overrides.put("spring.flyway.password", flywayPassword);
        overrides.put("spring.flyway.locations", MIGRATION_LOCATION);
        overrides.put("spring.main.web-application-type", "none");
        overrides.put("spring.jpa.hibernate.ddl-auto", "validate");
        overrides.put("app.jwt.secret", jwtSecret);

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(FoodDeliveryApplication.class)
                .web(WebApplicationType.NONE)
                .initializers(applicationContext -> applicationContext.getEnvironment().getPropertySources()
                        .addFirst(new MapPropertySource("firstAdminBootstrapIntegrationTest", overrides)))
                .run("--spring.profiles.active=first-admin-bootstrap-test",
                        "--spring.main.web-application-type=none")) {
            assertEquals(MIGRATION_LOCATION,
                    context.getEnvironment().getProperty("spring.flyway.locations"));
            assertCompleteSchema(context.getBean(JdbcTemplate.class));

            RoleRepository roles = context.getBean(RoleRepository.class);
            for (String name : Set.of("CUSTOMER", "RESTAURANT", "DELIVERY_PARTNER", "ADMIN")) {
                assertTrue(roles.findByName(name).isPresent(), "Missing role " + name);
            }
            UserRepository users = context.getBean(UserRepository.class);
            assertEquals(0, users.countUsersByRoleName("ADMIN"), "The fixture must contain no seeded Admin user");

            FirstAdminBootstrapService service = context.getBean(FirstAdminBootstrapService.class);
            PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
            TransactionTemplate transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> {
                assertEquals(0, users.countUsersByRoleName("ADMIN"));
                service.bootstrapFirstAdmin("Bootstrap Integration Admin", TEST_ADMIN_EMAIL,
                        TEST_ADMIN_PHONE, TEST_ADMIN_PASSWORD);

                User created = users.findByEmailIgnoreCase(TEST_ADMIN_EMAIL).orElseThrow();
                assertEquals(UserStatus.ACTIVE, created.getStatus());
                assertEquals(1, created.getRoles().size());
                assertEquals("ADMIN", created.getRoles().iterator().next().getName());
                assertFalse(created.getPasswordHashForAuthentication().equals(TEST_ADMIN_PASSWORD));
                assertTrue(encoder.matches(TEST_ADMIN_PASSWORD, created.getPasswordHashForAuthentication()));
                assertEquals(1, users.countUsersByRoleName("ADMIN"));
                assertThrows(IllegalStateException.class, () -> service.bootstrapFirstAdmin(
                        "Second Bootstrap Attempt", "second.bootstrap@example.test", "+15555550200",
                        "second-test-password-42"));
                assertEquals(1, users.countUsersByRoleName("ADMIN"));
                status.setRollbackOnly();
            });
            assertEquals(0, users.countUsersByRoleName("ADMIN"),
                    "The synthetic integration account must be rolled back after assertions.");
        }
    }

    private static void assertCompleteSchema(JdbcTemplate jdbc) {
        Set<String> actual = new HashSet<>(jdbc.queryForList("SHOW TABLES", String.class));
        assertTrue(actual.containsAll(REQUIRED_TABLES), "The test fixture did not create every MEALISTA table.");
    }

    private static void assertFreshEmptySchema(String url, String user, String password) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, user, password)) {
            if (!DATABASE_NAME.equals(connection.getCatalog())) {
                throw new IllegalStateException("The integration connection resolved to an unexpected database.");
            }
            try (ResultSet tables = connection.getMetaData().getTables(DATABASE_NAME, null, "%", new String[] {"TABLE"})) {
                if (tables.next()) {
                    throw new IllegalStateException("The disposable integration schema must be empty; refusing to migrate it.");
                }
            }
        }
    }

    private static String env(String name) {
        return System.getenv(name);
    }

    private static String requiredEnv(String name) {
        String value = env(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Explicit integration test is enabled but " + name + " is missing.");
        }
        return value;
    }
}
