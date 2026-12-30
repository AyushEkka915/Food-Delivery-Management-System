package com.fooddelivery.service.delivery;

import com.fooddelivery.dto.delivery.DeliverySimulationResponse;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.tracking.TrackingCoordinate;
import com.fooddelivery.dto.tracking.TrackingRouteResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.routing.GeoPoint;
import com.fooddelivery.service.routing.OsrmRoutingService;
import com.fooddelivery.service.routing.RoadRoute;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

/** In-memory, explicitly opt-in route playback for a local seedless-demo run. */
@Service
@Profile("seedless-demo")
public class DeliverySimulationService implements DeliverySimulationTracking {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final String PARTNER_ROLE = "ROLE_DELIVERY_PARTNER";
    private final boolean enabled;
    private final double speedMultiplier;
    private final DeliveryAssignmentRepository assignments;
    private final DeliverySimulationAssignmentGuard assignmentGuard;
    private final OsrmRoutingService routing;
    private final Clock clock;
    private final ConcurrentMap<Long, Session> sessions = new ConcurrentHashMap<>();

    public DeliverySimulationService(@Value("${mealista.delivery.simulation.enabled:false}") boolean enabled,
            @Value("${mealista.delivery.simulation.speed-multiplier:20}") double speedMultiplier,
            DeliveryAssignmentRepository assignments, DeliverySimulationAssignmentGuard assignmentGuard,
            OsrmRoutingService routing, Clock clock) {
        this.enabled = enabled;
        this.speedMultiplier = Double.isFinite(speedMultiplier) && speedMultiplier >= 1 && speedMultiplier <= 120
                ? speedMultiplier : 20;
        this.assignments = assignments;
        this.assignmentGuard = assignmentGuard;
        this.routing = routing;
        this.clock = clock;
    }

    public DeliverySimulationResponse start(long assignmentId, AuthenticatedUser principal) {
        requireEnabled();
        long userId = requirePrincipal(principal);
        // Read a scoped snapshot and call OSRM before taking lifecycle row locks.
        DeliveryAssignment snapshot = assignments.findForSimulationByIdAndPartnerUserId(assignmentId, userId)
                .orElseThrow(DeliverySimulationService::notFound);
        if (snapshot.getPartner() == null || !"APPROVED".equals(snapshot.getPartner().getStatus())
                || snapshot.getPartner().getUser() == null
                || snapshot.getPartner().getUser().getStatus() != com.fooddelivery.entity.enums.UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACTIVE_APPROVED_PARTNER_REQUIRED",
                    "An active approved delivery partner is required");
        }
        requireAccepted(snapshot);
        Order order = snapshot.getOrder();
        DeliveryAddressSnapshot address = DeliveryAddressSnapshot.fromJsonMap(order.getAddressSnapshot());
        Location restaurant = order.getRestaurant().getLocation();
        if (restaurant == null || restaurant.getLatitude() == null || restaurant.getLongitude() == null
                || address.latitude() == null || address.longitude() == null) {
            throw conflict("SIMULATION_COORDINATES_REQUIRED", "Restaurant and delivery address coordinates are required");
        }
        RoadRoute route = routing.route(new GeoPoint(restaurant.getLatitude(), restaurant.getLongitude()),
                new GeoPoint(address.latitude(), address.longitude()));
        List<Point> points = points(route.geometry());
        long orderId = order.getId();
        assignmentGuard.validate(assignmentId, userId, orderId);
        Session session = new Session(assignmentId, userId, route, points, nowInstant(), points.getFirst(), now(), 0, null);
        sessions.put(assignmentId, session);
        return response(session, 0);
    }

    public List<DeliveryPartnerOfferResponse> activeAssignments(AuthenticatedUser principal) {
        requireEnabled();
        return assignments.findAcceptedAssignmentsForPartnerUserId(requirePrincipal(principal));
    }

    public DeliverySimulationResponse pause(long id, AuthenticatedUser principal) {
        Session session = ownedSession(id, principal);
        synchronized (session) {
            if (session.pausedAt == null) session.pausedAt = clock.millis();
        }
        return status(id, principal);
    }

    public DeliverySimulationResponse resume(long id, AuthenticatedUser principal) {
        Session session = ownedSession(id, principal);
        synchronized (session) {
            if (session.pausedAt != null) {
                session.pausedMillis += Math.max(0, clock.millis() - session.pausedAt);
                session.pausedAt = null;
            }
        }
        return status(id, principal);
    }

    public DeliverySimulationResponse stop(long id, AuthenticatedUser principal) {
        Session session = ownedSession(id, principal);
        sessions.remove(id, session);
        return new DeliverySimulationResponse(id, "STOPPED", 0, null, now(), "SIMULATED");
    }

    public DeliverySimulationResponse status(long id, AuthenticatedUser principal) {
        requireEnabled();
        long userId = requirePrincipal(principal);
        Session session = sessions.get(id);
        if (session == null) throw conflict("SIMULATION_NOT_RUNNING", "No delivery simulation is running");
        // Owner is revalidated by the locked lookup before any simulated location is written.
        return advanceOwned(session, userId);
    }

    public DeliverySimulationResponse getStatus(long id, AuthenticatedUser principal) { return status(id, principal); }

    @Override
    public boolean advanceForTracking(long assignmentId, String assignmentStatus, String orderStatus) {
        Session session = sessions.get(assignmentId);
        if (session == null) return false;
        if (terminal(assignmentStatus, orderStatus)) {
            sessions.remove(assignmentId, session);
            return false;
        }
        try {
            advanceOwned(session, session.partnerUserId);
            return true;
        } catch (ApiException exception) {
            sessions.remove(assignmentId, session);
            return false;
        }
    }

    @Override public boolean isSimulated(long assignmentId) { return sessions.containsKey(assignmentId); }

    @Override
    public SimulatedPosition positionForTracking(long assignmentId) {
        Session session = sessions.get(assignmentId);
        if (session == null) return null;
        synchronized (session) {
            return new SimulatedPosition(new TrackingCoordinate(session.currentPoint.lat, session.currentPoint.lon),
                    session.updatedAt, progress(session));
        }
    }

    @Override
    public TrackingRouteResponse routeForTracking(long assignmentId) {
        Session session = sessions.get(assignmentId);
        if (session == null) return null;
        int progress = progress(session);
        double remaining = Math.max(0, 1 - progress / 100.0);
        return new TrackingRouteResponse("SIMULATED_ROUTE", session.route.geometry(),
                session.route.distanceMeters() * remaining, session.route.durationSeconds() * remaining,
                LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE));
    }

    @Override public void stopIfTerminal(long assignmentId, String assignmentStatus, String orderStatus) {
        if (terminal(assignmentStatus, orderStatus)) sessions.remove(assignmentId);
    }

    private DeliverySimulationResponse advanceOwned(Session session, long userId) {
        int progress = progress(session);
        if (progress >= 100) synchronized (session) { if (session.pausedAt == null) session.pausedAt = clock.millis(); }
        Point point = interpolate(session.points, progress / 100.0);
        assignmentGuard.validate(session.assignmentId, userId, null);
        synchronized (session) { session.currentPoint = point; session.updatedAt = now(); }
        return response(session, progress);
    }

    private int progress(Session session) {
        synchronized (session) {
            long elapsed = session.pausedAt == null ? clock.millis() - session.startedAt - session.pausedMillis
                    : session.pausedAt - session.startedAt - session.pausedMillis;
            double routeMillis = session.route.durationSeconds() * 1000.0 / speedMultiplier;
            return (int) Math.max(0, Math.min(100, Math.floor(elapsed * 100.0 / routeMillis)));
        }
    }

    private Session ownedSession(long id, AuthenticatedUser principal) {
        requireEnabled();
        long userId = requirePrincipal(principal);
        Session session = sessions.get(id);
        if (session == null || session.partnerUserId != userId) throw notFound();
        return session;
    }

    private static void requireAccepted(DeliveryAssignment assignment) {
        if (!DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())
                && !DeliveryAssignmentStatus.PICKED_UP.name().equals(assignment.getStatus())) {
            throw conflict("SIMULATION_ASSIGNMENT_NOT_ACCEPTED", "Simulation requires an accepted active assignment");
        }
        if (terminal(assignment.getStatus(), assignment.getOrder().getStatus())) {
            throw conflict("SIMULATION_ASSIGNMENT_TERMINAL", "Simulation cannot run for a completed or cancelled delivery");
        }
        String orderStatus = assignment.getOrder().getStatus();
        if (!"ASSIGNED".equals(orderStatus) && !"PICKED_UP".equals(orderStatus)
                && !"OUT_FOR_DELIVERY".equals(orderStatus)) {
            throw conflict("SIMULATION_ORDER_NOT_ACTIVE", "Simulation requires an active assigned delivery");
        }
    }

    private void requireEnabled() {
        if (!enabled) throw new ApiException(HttpStatus.FORBIDDEN, "SIMULATION_DISABLED", "Demonstration GPS simulation is disabled");
    }

    private static long requirePrincipal(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).noneMatch(PARTNER_ROLE::equals)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_ROLE_REQUIRED", "A delivery-partner account is required");
        }
        return principal.getUserId();
    }

    private DeliverySimulationResponse response(Session session, int progress) {
        Point point;
        LocalDateTime updatedAt;
        synchronized (session) { point = session.currentPoint; updatedAt = session.updatedAt; }
        TrackingCoordinate coordinate = new TrackingCoordinate(point.lat, point.lon);
        String status = progress >= 100 ? "ARRIVED" : session.pausedAt == null ? "RUNNING" : "PAUSED";
        return new DeliverySimulationResponse(session.assignmentId, status, progress, coordinate,
                updatedAt, "SIMULATED");
    }

    private static List<Point> points(Map<String, Object> geometry) {
        Object raw = geometry.get("coordinates");
        if (!(raw instanceof List<?> list) || list.size() < 2) throw conflict("SIMULATION_ROUTE_INVALID", "OSRM route geometry is unavailable");
        List<Point> result = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof List<?> pair) || pair.size() < 2 || !(pair.get(0) instanceof Number lon) || !(pair.get(1) instanceof Number lat)) {
                throw conflict("SIMULATION_ROUTE_INVALID", "OSRM route geometry is invalid");
            }
            result.add(new Point(java.math.BigDecimal.valueOf(lat.doubleValue()), java.math.BigDecimal.valueOf(lon.doubleValue())));
        }
        return List.copyOf(result);
    }

    private static Point interpolate(List<Point> points, double fraction) {
        if (fraction <= 0) return points.getFirst();
        if (fraction >= 1) return points.getLast();
        double[] lengths = new double[points.size()];
        double total = 0;
        for (int i = 1; i < points.size(); i++) { total += distance(points.get(i - 1), points.get(i)); lengths[i] = total; }
        double target = total * fraction;
        for (int i = 1; i < points.size(); i++) if (lengths[i] >= target) {
            double segment = lengths[i] - lengths[i - 1];
            double portion = segment == 0 ? 0 : (target - lengths[i - 1]) / segment;
            Point a = points.get(i - 1), b = points.get(i);
            return new Point(a.lat.add(b.lat.subtract(a.lat).multiply(java.math.BigDecimal.valueOf(portion))),
                    a.lon.add(b.lon.subtract(a.lon).multiply(java.math.BigDecimal.valueOf(portion))));
        }
        return points.getLast();
    }

    private static double distance(Point a, Point b) {
        double lat1 = Math.toRadians(a.lat.doubleValue()), lat2 = Math.toRadians(b.lat.doubleValue());
        double dlat = lat2 - lat1, dlon = Math.toRadians(b.lon.doubleValue() - a.lon.doubleValue());
        double h = Math.sin(dlat / 2) * Math.sin(dlat / 2) + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dlon / 2) * Math.sin(dlon / 2);
        return 6371000 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
    }

    private static boolean terminal(String assignment, String order) {
        boolean assignmentTerminal = assignment != null && !DeliveryAssignmentStatus.ASSIGNED.name().equals(assignment)
                && !DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment)
                && !DeliveryAssignmentStatus.PICKED_UP.name().equals(assignment);
        return assignmentTerminal || "DELIVERED".equals(order) || "REJECTED".equals(order)
                || "CANCELLED".equals(order) || "DELIVERY_FAILED".equals(order);
    }
    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE); }
    private long nowInstant() { return clock.millis(); }
    private static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_ASSIGNMENT_NOT_FOUND", "Delivery assignment was not found"); }
    private static ApiException conflict(String code, String message) { return new ApiException(HttpStatus.CONFLICT, code, message); }
    private static final class Session {
        private final long assignmentId; private final long partnerUserId;
        private final RoadRoute route; private final List<Point> points; private final long startedAt;
        private Point currentPoint; private LocalDateTime updatedAt;
        private long pausedMillis; private Long pausedAt;
        private Session(long assignmentId, long partnerUserId, RoadRoute route, List<Point> points, long startedAt,
                Point currentPoint, LocalDateTime updatedAt, long pausedMillis, Long pausedAt) {
            this.assignmentId = assignmentId; this.partnerUserId = partnerUserId;
            this.route = route; this.points = points; this.startedAt = startedAt; this.currentPoint = currentPoint;
            this.updatedAt = updatedAt; this.pausedMillis = pausedMillis; this.pausedAt = pausedAt;
        }
    }
    private record Point(java.math.BigDecimal lat, java.math.BigDecimal lon) { }
}
