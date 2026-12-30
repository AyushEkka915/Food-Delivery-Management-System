package com.fooddelivery.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DeliveryPropertiesTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DeliveryPropertiesConfiguration.class);

    @Test
    void bindsApprovedDefaults() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            DeliveryAssignmentProperties assignment = context.getBean(DeliveryAssignmentProperties.class);
            DeliveryPartnerProperties partner = context.getBean(DeliveryPartnerProperties.class);
            assertThat(assignment.getResponseTimeoutSeconds()).isEqualTo(120);
            assertThat(assignment.getTimeoutProcessorIntervalMillis()).isEqualTo(5000);
            assertThat(assignment.getTimeoutProcessorBatchSize()).isEqualTo(100);
            assertThat(assignment.getPoolReleaseProcessorIntervalMillis()).isEqualTo(5000);
            assertThat(assignment.getPoolReleaseProcessorBatchSize()).isEqualTo(100);
            assertThat(assignment.getPoolExpirationProcessorIntervalMillis()).isEqualTo(5000);
            assertThat(assignment.getPoolExpirationProcessorBatchSize()).isEqualTo(100);
            assertThat(assignment.getOpenPoolRadiusKm()).isEqualByComparingTo("3.00");
            assertThat(assignment.getOpenPoolLifetimeMinutes()).isEqualTo(30);
            assertThat(assignment.getPollingIntervalSeconds()).isEqualTo(10);
            assertThat(assignment.getPoolDefaultPageSize()).isEqualTo(20);
            assertThat(assignment.getPoolMaxPageSize()).isEqualTo(50);
            assertThat(partner.getLocationMaxAgeSeconds()).isEqualTo(300);
        });
    }

    @Test
    void rejectsRadiusOutsideApprovedRangeOrWithExcessScale() {
        contextRunner.withPropertyValues("delivery.assignment.open-pool-radius-km=0.99")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.open-pool-radius-km=15.01")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.open-pool-radius-km=3.001")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsNonPositiveDurationsAndPageSizeInconsistency() {
        contextRunner.withPropertyValues("delivery.assignment.response-timeout-seconds=0")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.timeout-processor-interval-millis=999")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.timeout-processor-batch-size=0")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-release-processor-interval-millis=999")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-release-processor-batch-size=501")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-expiration-processor-interval-millis=999")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-expiration-processor-batch-size=0")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-expiration-processor-batch-size=501")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.open-pool-lifetime-minutes=-1")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-default-page-size=51")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.assignment.pool-default-page-size=30",
                        "delivery.assignment.pool-max-page-size=20")
                .run(context -> assertThat(context).hasFailed());
        contextRunner.withPropertyValues("delivery.partner.location-max-age-seconds=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
