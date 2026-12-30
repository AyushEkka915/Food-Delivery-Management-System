package com.fooddelivery.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "delivery.assignment")
public class DeliveryAssignmentProperties {
    @Min(1)
    private int responseTimeoutSeconds = 120;

    @Min(1000)
    private int timeoutProcessorIntervalMillis = 5000;

    @Min(1)
    @Max(500)
    private int timeoutProcessorBatchSize = 100;

    @Min(1000)
    private int poolReleaseProcessorIntervalMillis = 5000;

    @Min(1)
    @Max(500)
    private int poolReleaseProcessorBatchSize = 100;

    @Min(1000)
    private int poolExpirationProcessorIntervalMillis = 5000;

    @Min(1)
    @Max(500)
    private int poolExpirationProcessorBatchSize = 100;

    @NotNull
    @DecimalMin("1.00")
    @DecimalMax("15.00")
    @Digits(integer = 2, fraction = 2)
    private BigDecimal openPoolRadiusKm = new BigDecimal("3.00");

    @Min(1)
    private int openPoolLifetimeMinutes = 30;

    @Min(1)
    private int pollingIntervalSeconds = 10;

    @Min(1)
    @Max(50)
    private int poolDefaultPageSize = 20;

    @Min(1)
    @Max(50)
    private int poolMaxPageSize = 50;

    @AssertTrue(message = "pool-default-page-size must not exceed pool-max-page-size")
    public boolean isPoolDefaultPageSizeWithinMaximum() {
        return poolDefaultPageSize <= poolMaxPageSize;
    }

    public int getResponseTimeoutSeconds() { return responseTimeoutSeconds; }
    public void setResponseTimeoutSeconds(int value) { responseTimeoutSeconds = value; }
    public int getTimeoutProcessorIntervalMillis() { return timeoutProcessorIntervalMillis; }
    public void setTimeoutProcessorIntervalMillis(int value) { timeoutProcessorIntervalMillis = value; }
    public int getTimeoutProcessorBatchSize() { return timeoutProcessorBatchSize; }
    public void setTimeoutProcessorBatchSize(int value) { timeoutProcessorBatchSize = value; }
    public int getPoolReleaseProcessorIntervalMillis() { return poolReleaseProcessorIntervalMillis; }
    public void setPoolReleaseProcessorIntervalMillis(int value) { poolReleaseProcessorIntervalMillis = value; }
    public int getPoolReleaseProcessorBatchSize() { return poolReleaseProcessorBatchSize; }
    public void setPoolReleaseProcessorBatchSize(int value) { poolReleaseProcessorBatchSize = value; }
    public int getPoolExpirationProcessorIntervalMillis() { return poolExpirationProcessorIntervalMillis; }
    public void setPoolExpirationProcessorIntervalMillis(int value) { poolExpirationProcessorIntervalMillis = value; }
    public int getPoolExpirationProcessorBatchSize() { return poolExpirationProcessorBatchSize; }
    public void setPoolExpirationProcessorBatchSize(int value) { poolExpirationProcessorBatchSize = value; }
    public BigDecimal getOpenPoolRadiusKm() { return openPoolRadiusKm; }
    public void setOpenPoolRadiusKm(BigDecimal value) { openPoolRadiusKm = value; }
    public int getOpenPoolLifetimeMinutes() { return openPoolLifetimeMinutes; }
    public void setOpenPoolLifetimeMinutes(int value) { openPoolLifetimeMinutes = value; }
    public int getPollingIntervalSeconds() { return pollingIntervalSeconds; }
    public void setPollingIntervalSeconds(int value) { pollingIntervalSeconds = value; }
    public int getPoolDefaultPageSize() { return poolDefaultPageSize; }
    public void setPoolDefaultPageSize(int value) { poolDefaultPageSize = value; }
    public int getPoolMaxPageSize() { return poolMaxPageSize; }
    public void setPoolMaxPageSize(int value) { poolMaxPageSize = value; }
}
