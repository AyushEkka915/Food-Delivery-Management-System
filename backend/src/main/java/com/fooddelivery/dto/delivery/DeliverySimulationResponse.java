package com.fooddelivery.dto.delivery;

import com.fooddelivery.dto.tracking.TrackingCoordinate;
import java.time.LocalDateTime;

/** Explicitly identifies demonstration coordinates; these are not GPS readings. */
public record DeliverySimulationResponse(Long assignmentId, String status, int progressPercent,
        TrackingCoordinate coordinate, LocalDateTime locationUpdatedAt, String locationSource) { }
