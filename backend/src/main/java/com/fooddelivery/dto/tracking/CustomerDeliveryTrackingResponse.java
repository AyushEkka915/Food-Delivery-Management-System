package com.fooddelivery.dto.tracking;

import java.time.LocalDateTime;

public record CustomerDeliveryTrackingResponse(Long orderId, String orderStatus, String assignmentStatus,
        boolean trackingAvailable, String trackingStatus, TrackingCoordinate restaurant,
        TrackingCoordinate destination, TrackingCoordinate deliveryPartner,
        LocalDateTime partnerLocationUpdatedAt, boolean partnerLocationFresh, String locationSource,
        TrackingRouteResponse route) { }
