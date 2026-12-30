package com.fooddelivery.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "delivery.partner")
public class DeliveryPartnerProperties {
    @Min(1)
    private int locationMaxAgeSeconds = 300;

    public int getLocationMaxAgeSeconds() { return locationMaxAgeSeconds; }
    public void setLocationMaxAgeSeconds(int value) { locationMaxAgeSeconds = value; }
}
