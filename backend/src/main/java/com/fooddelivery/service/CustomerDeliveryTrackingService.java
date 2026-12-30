package com.fooddelivery.service;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.tracking.CustomerDeliveryTrackingResponse;
import com.fooddelivery.dto.tracking.TrackingCoordinate;
import com.fooddelivery.dto.tracking.TrackingRouteResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderStatus;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.routing.GeoPoint;
import com.fooddelivery.service.routing.OsrmRoutingService;
import com.fooddelivery.service.routing.RoadRoute;
import com.fooddelivery.service.routing.RoutingUnavailableException;
import com.fooddelivery.service.delivery.DeliverySimulationTracking;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

@Service
public class CustomerDeliveryTrackingService {
    private static final String CUSTOMER_AUTHORITY = "ROLE_CUSTOMER";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final Duration ROUTE_MIN_INTERVAL = Duration.ofSeconds(10);
    private static final Duration ROUTE_STALE_LIMIT = Duration.ofSeconds(60);
    private static final Duration CACHE_RETENTION = Duration.ofMinutes(2);
    private static final int MAX_CACHE_ENTRIES = 1500;

    private final OrderRepository orders;
    private final DeliveryAssignmentRepository assignments;
    private final UserRepository users;
    private final DeliveryPartnerProperties partnerProperties;
    private final OsrmRoutingService routing;
    private final Clock clock;
    private final DeliverySimulationTracking simulation;
    private final ConcurrentMap<Long, CachedRoute> routeCache = new ConcurrentHashMap<>();

    public CustomerDeliveryTrackingService(OrderRepository orders, DeliveryAssignmentRepository assignments,
            UserRepository users, DeliveryPartnerProperties partnerProperties, OsrmRoutingService routing, Clock clock) {
        this(orders, assignments, users, partnerProperties, routing, clock, null);
    }

    @Autowired
    public CustomerDeliveryTrackingService(OrderRepository orders, DeliveryAssignmentRepository assignments,
            UserRepository users, DeliveryPartnerProperties partnerProperties, OsrmRoutingService routing, Clock clock,
            DeliverySimulationTracking simulation) {
        this.orders = orders;
        this.assignments = assignments;
        this.users = users;
        this.partnerProperties = partnerProperties;
        this.routing = routing;
        this.clock = clock;
        this.simulation = simulation;
    }

    public CustomerDeliveryTrackingResponse getTracking(long orderId, AuthenticatedUser principal) {
        long customerId = requireActiveCustomer(principal);
        Order order = orders.findForDeliveryTrackingByIdAndCustomerId(orderId, customerId)
                .orElseThrow(CustomerDeliveryTrackingService::orderNotFound);
        DeliveryAssignment assignment = assignments.findFirstByOrder_IdOrderByIdDesc(orderId).orElse(null);
        TrackingCoordinate restaurant = coordinates(order.getRestaurant().getLocation());
        DeliveryAddressSnapshot snapshot = DeliveryAddressSnapshot.fromJsonMap(order.getAddressSnapshot());
        TrackingCoordinate destination = coordinates(snapshot.latitude(), snapshot.longitude());
        String assignmentStatus = assignment == null ? null : assignment.getStatus();

        if (assignment != null && simulation != null) {
            simulation.stopIfTerminal(assignment.getId(), assignmentStatus, order.getStatus());
            if (DeliveryAssignmentStatus.ACCEPTED.name().equals(assignmentStatus)
                    || DeliveryAssignmentStatus.PICKED_UP.name().equals(assignmentStatus)) {
                simulation.advanceForTracking(assignment.getId(), assignmentStatus, order.getStatus());
                assignment = assignments.findFirstByOrder_IdOrderByIdDesc(orderId).orElse(assignment);
                assignmentStatus = assignment.getStatus();
            }
        }

        if (OrderStatus.DELIVERED.name().equals(order.getStatus())
                || DeliveryAssignmentStatus.COMPLETED.name().equals(assignmentStatus)) {
            routeCache.remove(orderId);
            return response(orderId, order.getStatus(), assignmentStatus, false, "DELIVERY_COMPLETED",
                    restaurant, destination, null, null, false, unavailable("DELIVERY_COMPLETED"));
        }
        if (assignment == null) {
            routeCache.remove(orderId);
            return response(orderId, order.getStatus(), null, false, "NO_ASSIGNMENT",
                    restaurant, destination, null, null, false, unavailable("NO_ASSIGNMENT"));
        }
        if (!DeliveryAssignmentStatus.ACCEPTED.name().equals(assignmentStatus)
                && !DeliveryAssignmentStatus.PICKED_UP.name().equals(assignmentStatus)) {
            routeCache.remove(orderId);
            String state = DeliveryAssignmentStatus.ASSIGNED.name().equals(assignmentStatus)
                    ? "WAITING_FOR_PARTNER_ACCEPTANCE" : "DELIVERY_NOT_ACTIVE";
            return response(orderId, order.getStatus(), assignmentStatus, false, state,
                    restaurant, destination, null, null, false, unavailable(state));
        }
        if (!OrderStatus.ASSIGNED.name().equals(order.getStatus())
                && !OrderStatus.PICKED_UP.name().equals(order.getStatus())
                && !OrderStatus.OUT_FOR_DELIVERY.name().equals(order.getStatus())) {
            return response(orderId, order.getStatus(), assignmentStatus, false, "DELIVERY_NOT_ACTIVE",
                    restaurant, destination, null, null, false, unavailable("DELIVERY_NOT_ACTIVE"));
        }

        Location partnerLocation = assignment.getPartner().getCurrentLocation();
        TrackingCoordinate partner = coordinates(partnerLocation);
        LocalDateTime updatedAt = assignment.getPartner().getLocationUpdatedAt();
        boolean simulated = simulation != null && simulation.isSimulated(assignment.getId());
        if (simulated) {
            com.fooddelivery.service.delivery.SimulatedPosition position = simulation.positionForTracking(assignment.getId());
            if (position != null) { partner = position.coordinate(); updatedAt = position.updatedAt(); }
        }
        boolean fresh = isFresh(partner, updatedAt);
        String trackingStatus = fresh ? "ACTIVE" : partner == null ? "PARTNER_COORDINATES_MISSING" : "PARTNER_LOCATION_STALE";
        TrackingRouteResponse route = simulation != null ? simulation.routeForTracking(assignment.getId()) : null;
        if (route == null) route = calculateRoute(orderId, partner, destination, fresh);
        return response(orderId, order.getStatus(), assignmentStatus, true, trackingStatus,
                restaurant, destination, partner, updatedAt, fresh, route,
                simulated ? "SIMULATED" : "MANUAL");
    }

    private TrackingRouteResponse calculateRoute(long orderId, TrackingCoordinate partner,
            TrackingCoordinate destination, boolean fresh) {
        if (partner == null) return unavailable("PARTNER_COORDINATES_MISSING");
        if (destination == null) return unavailable("DESTINATION_COORDINATES_MISSING");
        if (!fresh) return unavailable("PARTNER_LOCATION_STALE");
        GeoPoint origin = new GeoPoint(partner.latitude(), partner.longitude());
        GeoPoint target = new GeoPoint(destination.latitude(), destination.longitude());
        LocalDateTime now = now();
        CachedRoute cached = routeCache.get(orderId);
        if (cached != null && same(cached.origin(), origin) && same(cached.destination(), target)
                && Duration.between(cached.calculatedAt(), now).compareTo(ROUTE_MIN_INTERVAL) < 0) {
            return available(cached, "AVAILABLE");
        }
        if (cached != null && Duration.between(cached.calculatedAt(), now).compareTo(ROUTE_MIN_INTERVAL) < 0) {
            return available(cached, "ROUTE_REFRESH_THROTTLED");
        }
        try {
            RoadRoute roadRoute = routing.route(origin, target);
            CachedRoute freshRoute = new CachedRoute(origin, target, roadRoute, now);
            routeCache.put(orderId, freshRoute);
            trimCache(now);
            return available(freshRoute, "AVAILABLE");
        } catch (RoutingUnavailableException | IllegalArgumentException exception) {
            if (cached != null && Duration.between(cached.calculatedAt(), now).compareTo(ROUTE_STALE_LIMIT) <= 0) {
                return available(cached, "ROUTE_STALE");
            }
            return unavailable("ROUTE_UNAVAILABLE");
        }
    }

    private void trimCache(LocalDateTime now) {
        routeCache.entrySet().removeIf(entry -> Duration.between(entry.getValue().calculatedAt(), now)
                .compareTo(CACHE_RETENTION) > 0);
        if (routeCache.size() > MAX_CACHE_ENTRIES) {
            routeCache.keySet().stream().limit(routeCache.size() - MAX_CACHE_ENTRIES).forEach(routeCache::remove);
        }
    }

    private boolean isFresh(TrackingCoordinate location, LocalDateTime updatedAt) {
        if (location == null || updatedAt == null) return false;
        LocalDateTime current = now();
        return !updatedAt.isBefore(current.minusSeconds(partnerProperties.getLocationMaxAgeSeconds()))
                && !updatedAt.isAfter(current);
    }

    private static boolean same(GeoPoint first, GeoPoint second) {
        return first.latitude().compareTo(second.latitude()) == 0
                && first.longitude().compareTo(second.longitude()) == 0;
    }

    private static TrackingCoordinate coordinates(Location location) {
        return location == null ? null : coordinates(location.getLatitude(), location.getLongitude());
    }

    private static TrackingCoordinate coordinates(java.math.BigDecimal latitude, java.math.BigDecimal longitude) {
        return latitude == null || longitude == null ? null : new TrackingCoordinate(latitude, longitude);
    }

    private static TrackingRouteResponse available(CachedRoute cached, String status) {
        return new TrackingRouteResponse(status, cached.route().geometry(), cached.route().distanceMeters(),
                cached.route().durationSeconds(), cached.calculatedAt());
    }

    private static TrackingRouteResponse unavailable(String status) {
        return new TrackingRouteResponse(status, null, null, null, null);
    }

    private static CustomerDeliveryTrackingResponse response(long orderId, String orderStatus, String assignmentStatus,
            boolean trackingAvailable, String trackingStatus, TrackingCoordinate restaurant,
            TrackingCoordinate destination, TrackingCoordinate partner, LocalDateTime updatedAt,
            boolean fresh, TrackingRouteResponse route) {
        return new CustomerDeliveryTrackingResponse(orderId, orderStatus, assignmentStatus, trackingAvailable,
                trackingStatus, restaurant, destination, partner, updatedAt, fresh, "MANUAL", route);
    }

    private static CustomerDeliveryTrackingResponse response(long orderId, String orderStatus, String assignmentStatus,
            boolean trackingAvailable, String trackingStatus, TrackingCoordinate restaurant,
            TrackingCoordinate destination, TrackingCoordinate partner, LocalDateTime updatedAt,
            boolean fresh, TrackingRouteResponse route, String source) {
        return new CustomerDeliveryTrackingResponse(orderId, orderStatus, assignmentStatus, trackingAvailable,
                trackingStatus, restaurant, destination, partner, updatedAt, fresh, source, route);
    }

    private long requireActiveCustomer(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        if (principal.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .noneMatch(CUSTOMER_AUTHORITY::equals)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CUSTOMER_ROLE_REQUIRED", "Only customers can track orders");
        }
        User customer = users.findById(principal.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND", "Customer account was not found"));
        if (customer.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active customer account is required");
        }
        return customer.getId();
    }

    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE); }

    private static ApiException orderNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order was not found");
    }

    private record CachedRoute(GeoPoint origin, GeoPoint destination, RoadRoute route, LocalDateTime calculatedAt) { }
}
