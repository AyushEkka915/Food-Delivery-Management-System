package com.fooddelivery.bootstrap;

import com.fooddelivery.service.admin.FirstAdminBootstrapService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** One-shot operator command, available only when the admin-bootstrap profile is explicitly active. */
@Component
@Profile("admin-bootstrap")
public class FirstAdminBootstrapRunner implements ApplicationRunner, EnvironmentAware {
    private static final Logger log = LoggerFactory.getLogger(FirstAdminBootstrapRunner.class);

    private final FirstAdminBootstrapService bootstrapService;
    private Environment environment;

    public FirstAdminBootstrapRunner(FirstAdminBootstrapService bootstrapService) {
        this.bootstrapService = bootstrapService;
    }

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        String enabled = AdminBootstrapEnvironmentPostProcessor.resolve(environment, "MEALISTA_ADMIN_BOOTSTRAP_ENABLED");
        if (enabled == null || enabled.isBlank() || "false".equalsIgnoreCase(enabled.trim())) return;
        if (!"true".equalsIgnoreCase(enabled.trim())) {
            throw new IllegalStateException("MEALISTA_ADMIN_BOOTSTRAP_ENABLED must be true or false.");
        }

        String name = required("MEALISTA_ADMIN_NAME");
        String email = required("MEALISTA_ADMIN_EMAIL");
        String phone = required("MEALISTA_ADMIN_PHONE");
        String password = required("MEALISTA_ADMIN_PASSWORD");
        bootstrapService.bootstrapFirstAdmin(name, email, phone, password);
        log.info("First Admin bootstrap completed. Stop the process and unset the bootstrap environment variables.");
    }

    private String required(String variableName) {
        String value = AdminBootstrapEnvironmentPostProcessor.resolve(environment, variableName);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Admin bootstrap is enabled but " + variableName + " is missing.");
        }
        return value;
    }
}
