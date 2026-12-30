package com.fooddelivery.bootstrap;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.Ordered;

/** Validates the explicitly approved bootstrap target before Spring creates a datasource or runs Flyway. */
public final class AdminBootstrapEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {
    private static final String PROFILE = "admin-bootstrap";
    private static final String FRESH_PROFILE = "fresh-install";
    private static final String SEEDLESS_PROFILE = "seedless-install";
    private static final String SEEDLESS_DEMO_PROFILE = "seedless-demo";
    private static final String STANDARD_MIGRATIONS_PROFILE = "standard-migrations";
    private static final String SEEDLESS_MIGRATIONS_PROFILE = "seedless-migrations";
    private static final String STANDARD_LOCATION = "classpath:db/migration";
    private static final String SEEDLESS_LOCATION = "classpath:db/migration/seedless-install";
    private static final String URL = "MEALISTA_ADMIN_BOOTSTRAP_DB_URL";
    private static final String APPROVED_URL = "MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_URL";
    private static final String APPROVED_NAME = "MEALISTA_ADMIN_BOOTSTRAP_APPROVED_DB_NAME";
    private static final String[] REQUIRED = {
        "MEALISTA_ADMIN_BOOTSTRAP_DB_USERNAME",
        "MEALISTA_ADMIN_BOOTSTRAP_DB_PASSWORD",
        "MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_USERNAME",
        "MEALISTA_ADMIN_BOOTSTRAP_FLYWAY_PASSWORD",
        "MEALISTA_ADMIN_NAME",
        "MEALISTA_ADMIN_EMAIL",
        "MEALISTA_ADMIN_PHONE",
        "MEALISTA_ADMIN_PASSWORD"
    };
    private static final String[] FORBIDDEN_DATABASES = {
        "food_delivery", "food_delivery_demo", "food_delivery_test"
    };

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        validateEnvironment(environment, System.getenv());
    }

    static void validateEnvironment(ConfigurableEnvironment environment, Map<String, String> values) {
        String[] activeProfiles = environment.getActiveProfiles();
        boolean bootstrap = contains(activeProfiles, PROFILE);
        boolean fresh = contains(activeProfiles, FRESH_PROFILE) || contains(activeProfiles, STANDARD_MIGRATIONS_PROFILE);
        boolean seedless = contains(activeProfiles, SEEDLESS_PROFILE) || contains(activeProfiles, SEEDLESS_MIGRATIONS_PROFILE);
        if (contains(activeProfiles, SEEDLESS_DEMO_PROFILE) || contains(activeProfiles, "seedless-demo-checkout")) {
            validateSeedlessDemoProfiles(activeProfiles);
        }
        if (fresh && seedless) {
            throw new IllegalStateException("fresh-install and seedless-install migration profiles cannot be active together.");
        }

        String bootstrapOptIn = resolve(environment, "MEALISTA_ADMIN_BOOTSTRAP_ENABLED");
        if (bootstrapOptIn == null || bootstrapOptIn.isBlank()) {
            bootstrapOptIn = resolve(values, "MEALISTA_ADMIN_BOOTSTRAP_ENABLED");
        }
        if (bootstrapOptIn != null && !bootstrapOptIn.isBlank()) {
            String normalized = bootstrapOptIn.trim();
            if (!"true".equalsIgnoreCase(normalized) && !"false".equalsIgnoreCase(normalized)) {
                throw new IllegalStateException("MEALISTA_ADMIN_BOOTSTRAP_ENABLED must be true or false.");
            }
            if (!bootstrap && "true".equalsIgnoreCase(normalized)) {
                throw new IllegalStateException("Admin bootstrap can only be enabled with the exclusive admin-bootstrap profile.");
            }
        }

        String applicationUrl = environment.getProperty("spring.datasource.url");
        String flywayUrl = environment.getProperty("spring.flyway.url");
        String migrationLocation = environment.getProperty("spring.flyway.locations");
        if (bootstrap) {
            validate(values, activeProfiles, applicationUrl, flywayUrl, migrationLocation);
        } else if (fresh || seedless) {
            String expectedLocation = seedless ? SEEDLESS_LOCATION : STANDARD_LOCATION;
            if (!expectedLocation.equals(migrationLocation)) {
                throw new IllegalStateException("The active installation profile does not resolve to its required Flyway migration location.");
            }
            if (seedless && (applicationUrl == null || applicationUrl.isBlank()
                    || flywayUrl == null || flywayUrl.isBlank() || !applicationUrl.equals(flywayUrl))) {
                throw new IllegalStateException("Seedless normal startup requires matching effective application and Flyway datasource URLs.");
            }
        }
    }

    private static boolean contains(String[] profiles, String profile) {
        return Arrays.asList(profiles).contains(profile);
    }

    private static void validateSeedlessDemoProfiles(String[] profiles) {
        for (String profile : profiles) {
            if (!profile.equals(SEEDLESS_DEMO_PROFILE) && !profile.equals("prod")
                    && !profile.equals(SEEDLESS_MIGRATIONS_PROFILE)
                    && !profile.equals("seedless-demo-checkout")) {
                throw new IllegalStateException("seedless-demo cannot be combined with another application profile.");
            }
        }
        if (!contains(profiles, "prod") || !contains(profiles, SEEDLESS_MIGRATIONS_PROFILE)
                || !contains(profiles, "seedless-demo-checkout")) {
            throw new IllegalStateException("seedless-demo requires its production and seedless migration profile group.");
        }
    }

    @Override
    public int getOrder() {
        // Run after ConfigData has loaded profile-specific files, but before context refresh creates data sources.
        return Ordered.LOWEST_PRECEDENCE;
    }

    static void validate(Map<String, String> values, String[] activeProfiles,
            String effectiveApplicationUrl, String effectiveFlywayUrl, String effectiveMigrationLocation) {
        if (activeProfiles.length != 1 || !PROFILE.equals(activeProfiles[0])) {
            throw new IllegalStateException("admin-bootstrap cannot be combined with any other Spring profile.");
        }
        if (!"true".equalsIgnoreCase(required(values, "MEALISTA_ADMIN_BOOTSTRAP_ENABLED").trim())) {
            throw new IllegalStateException("Admin bootstrap requires MEALISTA_ADMIN_BOOTSTRAP_ENABLED=true.");
        }
        for (String name : REQUIRED) required(values, name);

        String url = required(values, URL).trim();
        String approvedUrl = required(values, APPROVED_URL).trim();
        String approvedName = required(values, APPROVED_NAME).trim();
        if (effectiveApplicationUrl == null || effectiveApplicationUrl.isBlank()) {
            throw new IllegalStateException("The effective application datasource URL is missing.");
        }
        if (effectiveFlywayUrl == null || effectiveFlywayUrl.isBlank()) {
            throw new IllegalStateException("The effective Flyway datasource URL is missing.");
        }
        if (!url.equals(approvedUrl) || !effectiveApplicationUrl.equals(approvedUrl)) {
            throw new IllegalStateException("The effective application datasource URL does not match the explicitly approved URL.");
        }
        if (!effectiveFlywayUrl.equals(approvedUrl)) {
            throw new IllegalStateException("The effective Flyway datasource URL does not match the explicitly approved URL.");
        }
        if (!SEEDLESS_LOCATION.equals(effectiveMigrationLocation)) {
            throw new IllegalStateException("admin-bootstrap must use the seedless-install Flyway migration location.");
        }

        URI target;
        try {
            target = URI.create(url.substring("jdbc:".length()));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("The bootstrap datasource URL is invalid.");
        }
        String database = target.getPath() == null ? "" : target.getPath().replaceFirst("^/", "");
        if (!url.startsWith("jdbc:mysql://") || target.getHost() == null || target.getRawUserInfo() != null
                || database.isBlank() || database.contains("/") || target.getFragment() != null) {
            throw new IllegalStateException("The bootstrap datasource URL must identify one MySQL database without embedded credentials.");
        }
        if (!database.equals(approvedName)) {
            throw new IllegalStateException("The database name does not match the explicitly approved database name.");
        }
        for (String forbidden : FORBIDDEN_DATABASES) {
            if (forbidden.equals(database.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("Bootstrap is prohibited for this protected database target.");
            }
        }
        String query = target.getRawQuery();
        if (containsCredentialParameter(query)) {
            throw new IllegalStateException("Credentials must be supplied through the dedicated environment variables, not the JDBC URL.");
        }
    }

    private static boolean containsCredentialParameter(String query) {
        if (query == null) return false;
        for (String parameter : query.split("[&;]")) {
            int separator = parameter.indexOf('=');
            String rawName = separator < 0 ? parameter : parameter.substring(0, separator);
            String name = URLDecoder.decode(rawName, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            if (name.contains("user") || name.contains("pass") || name.contains("secret")
                    || name.contains("token") || name.contains("credential")) return true;
        }
        return false;
    }

    private static String required(Map<String, String> values, String name) {
        String value = resolve(values, name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Admin bootstrap configuration is missing " + name + ".");
        }
        return value;
    }

    static String resolve(Map<String, String> values, String mealistaName) {
        String mealoraName = mealistaName.replaceFirst("^MEALISTA_", "MEALORA_");
        String current = values.get(mealistaName);
        String legacy = values.get(mealoraName);
        boolean currentSet = current != null && !current.isBlank();
        boolean legacySet = legacy != null && !legacy.isBlank();
        if (currentSet && legacySet && !current.equals(legacy)) {
            throw new IllegalStateException("Conflicting MEALISTA and legacy MEALORA values for "
                    + mealistaName + "; supplied values are not shown.");
        }
        if (currentSet) return current;
        return legacySet ? legacy : null;
    }

    static String resolve(org.springframework.core.env.Environment environment, String mealistaName) {
        String mealoraName = mealistaName.replaceFirst("^MEALISTA_", "MEALORA_");
        String current = environment.getProperty(mealistaName);
        String legacy = environment.getProperty(mealoraName);
        boolean currentSet = current != null && !current.isBlank();
        boolean legacySet = legacy != null && !legacy.isBlank();
        if (currentSet && legacySet && !current.equals(legacy)) {
            throw new IllegalStateException("Conflicting MEALISTA and legacy MEALORA values for "
                    + mealistaName + "; supplied values are not shown.");
        }
        if (currentSet) return current;
        return legacySet ? legacy : null;
    }
}
