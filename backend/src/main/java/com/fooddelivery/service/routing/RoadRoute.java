package com.fooddelivery.service.routing;

import java.util.Map;

/** Validated OSRM result with a GeoJSON LineString geometry. */
public record RoadRoute(double distanceMeters, double durationSeconds, Map<String, Object> geometry) { }
