package com.fooddelivery.service.delivery;

import com.fooddelivery.dto.tracking.TrackingRouteResponse;

/** Optional hook used by customer tracking to advance a demo simulation. */
public interface DeliverySimulationTracking {
    boolean advanceForTracking(long assignmentId, String assignmentStatus, String orderStatus);
    boolean isSimulated(long assignmentId);
    void stopIfTerminal(long assignmentId, String assignmentStatus, String orderStatus);
    TrackingRouteResponse routeForTracking(long assignmentId);
    SimulatedPosition positionForTracking(long assignmentId);
}
