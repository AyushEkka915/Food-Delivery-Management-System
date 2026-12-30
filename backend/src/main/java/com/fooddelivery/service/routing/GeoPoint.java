package com.fooddelivery.service.routing;

import java.math.BigDecimal;

public record GeoPoint(BigDecimal latitude, BigDecimal longitude) {
    public GeoPoint {
        if (latitude == null || longitude == null
                || latitude.compareTo(BigDecimal.valueOf(-90)) < 0 || latitude.compareTo(BigDecimal.valueOf(90)) > 0
                || longitude.compareTo(BigDecimal.valueOf(-180)) < 0 || longitude.compareTo(BigDecimal.valueOf(180)) > 0) {
            throw new IllegalArgumentException("Route coordinates are missing or outside the supported range");
        }
    }
}
