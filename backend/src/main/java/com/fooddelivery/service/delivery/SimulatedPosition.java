package com.fooddelivery.service.delivery;

import com.fooddelivery.dto.tracking.TrackingCoordinate;
import java.time.LocalDateTime;

public record SimulatedPosition(TrackingCoordinate coordinate, LocalDateTime updatedAt, int progressPercent) { }
