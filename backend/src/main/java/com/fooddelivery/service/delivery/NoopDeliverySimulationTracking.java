package com.fooddelivery.service.delivery;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import com.fooddelivery.dto.tracking.TrackingRouteResponse;

@Component
@Profile("!seedless-demo")
public class NoopDeliverySimulationTracking implements DeliverySimulationTracking {
    @Override public boolean advanceForTracking(long assignmentId, String assignmentStatus, String orderStatus) { return false; }
    @Override public boolean isSimulated(long assignmentId) { return false; }
    @Override public void stopIfTerminal(long assignmentId, String assignmentStatus, String orderStatus) { }
    @Override public TrackingRouteResponse routeForTracking(long assignmentId) { return null; }
    @Override public SimulatedPosition positionForTracking(long assignmentId) { return null; }
}
