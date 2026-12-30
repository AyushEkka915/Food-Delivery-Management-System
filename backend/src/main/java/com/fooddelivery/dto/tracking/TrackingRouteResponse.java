package com.fooddelivery.dto.tracking;

import java.time.LocalDateTime;
import java.util.Map;

public record TrackingRouteResponse(String status, Map<String, Object> geometry,
        Double distanceMeters, Double durationSeconds, LocalDateTime calculatedAt) { }
