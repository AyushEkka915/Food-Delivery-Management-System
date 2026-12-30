package com.fooddelivery.bootstrap;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fooddelivery.service.admin.FirstAdminBootstrapService;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

class FirstAdminBootstrapRunnerTest {
    private static final String TEST_PASSWORD = "unit-test-password-42";
    private FirstAdminBootstrapService service;
    private MockEnvironment environment;
    private FirstAdminBootstrapRunner runner;

    @BeforeEach
    void setUp() {
        service = org.mockito.Mockito.mock(FirstAdminBootstrapService.class);
        environment = new MockEnvironment();
        runner = new FirstAdminBootstrapRunner(service);
        runner.setEnvironment(environment);
    }

    @Test
    void disabledOrMissingFlagDoesNotInvokeBootstrap() {
        runner.run(new DefaultApplicationArguments(new String[0]));
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "false");
        runner.run(new DefaultApplicationArguments(new String[0]));

        verify(service, never()).bootstrapFirstAdmin(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void enabledFlagRequiresAllValuesWithoutIncludingValuesInFailureMessage() {
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "true");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> runner.run(new DefaultApplicationArguments(new String[0])));

        org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("MEALISTA_ADMIN_NAME"));
        org.junit.jupiter.api.Assertions.assertFalse(error.getMessage().contains(TEST_PASSWORD));
        verify(service, never()).bootstrapFirstAdmin(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void enabledFlagPassesOperatorValuesToService() {
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "true");
        environment.setProperty("MEALISTA_ADMIN_NAME", "First Admin");
        environment.setProperty("MEALISTA_ADMIN_EMAIL", "first.admin@example.test");
        environment.setProperty("MEALISTA_ADMIN_PHONE", "+15555550123");
        environment.setProperty("MEALISTA_ADMIN_PASSWORD", TEST_PASSWORD);
        Logger logger = (Logger) LoggerFactory.getLogger(FirstAdminBootstrapRunner.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            runner.run(new DefaultApplicationArguments(new String[0]));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        verify(service).bootstrapFirstAdmin("First Admin", "first.admin@example.test", "+15555550123", TEST_PASSWORD);
        org.junit.jupiter.api.Assertions.assertTrue(appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage).noneMatch(message -> message.contains(TEST_PASSWORD)));
    }

    @Test
    void legacyMealoraVariablesRemainUsableDuringTransition() {
        environment.setProperty("MEALORA_ADMIN_BOOTSTRAP_ENABLED", "true");
        environment.setProperty("MEALORA_ADMIN_NAME", "Legacy Admin");
        environment.setProperty("MEALORA_ADMIN_EMAIL", "legacy.admin@example.test");
        environment.setProperty("MEALORA_ADMIN_PHONE", "+15555550124");
        environment.setProperty("MEALORA_ADMIN_PASSWORD", TEST_PASSWORD);

        runner.run(new DefaultApplicationArguments(new String[0]));

        verify(service).bootstrapFirstAdmin("Legacy Admin", "legacy.admin@example.test", "+15555550124", TEST_PASSWORD);
    }

    @Test
    void conflictingNewAndLegacyEnableValuesFailWithoutCallingService() {
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "true");
        environment.setProperty("MEALORA_ADMIN_BOOTSTRAP_ENABLED", "false");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> runner.run(new DefaultApplicationArguments(new String[0])));

        org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains("MEALISTA_ADMIN_BOOTSTRAP_ENABLED"));
        verify(service, never()).bootstrapFirstAdmin(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void malformedEnableFlagFailsWithoutCallingService() {
        environment.setProperty("MEALISTA_ADMIN_BOOTSTRAP_ENABLED", "yes");

        assertThrows(IllegalStateException.class, () -> runner.run(new DefaultApplicationArguments(new String[0])));

        verify(service, never()).bootstrapFirstAdmin(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString());
    }
}
