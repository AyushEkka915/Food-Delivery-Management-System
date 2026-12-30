package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.tracking.CustomerDeliveryTrackingResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CustomerDeliveryTrackingServiceTest {
    private static final long CUSTOMER_ID = 42L;
    private static final long ORDER_ID = 501L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 31, 17, 30);
    private OrderRepository orders;
    private DeliveryAssignmentRepository assignments;
    private UserRepository users;
    private OsrmRoutingService routing;
    private CustomerDeliveryTrackingService service;
    private Order order;
    private DeliveryAssignment assignment;
    private Location restaurantLocation;
    private Location partnerLocation;

    @BeforeEach void setUp() {
        orders = mock(OrderRepository.class);
        assignments = mock(DeliveryAssignmentRepository.class);
        users = mock(UserRepository.class);
        routing = mock(OsrmRoutingService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-10-31T12:00:00Z"), ZoneId.of("UTC"));
        DeliveryPartnerProperties properties = new DeliveryPartnerProperties();
        service = new CustomerDeliveryTrackingService(orders, assignments, users, properties, routing, clock);

        User customer = mock(User.class);
        when(customer.getId()).thenReturn(CUSTOMER_ID);
        when(customer.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(users.findById(CUSTOMER_ID)).thenReturn(Optional.of(customer));
        order = mock(Order.class);
        when(order.getId()).thenReturn(ORDER_ID);
        when(order.getStatus()).thenReturn("OUT_FOR_DELIVERY");
        when(order.getAddressSnapshot()).thenReturn(Map.of("label", "Home", "line1", "Private line",
                "city", "Town", "pincode", "12345", "latitude", new BigDecimal("24.530000"),
                "longitude", new BigDecimal("81.300000")));
        Restaurant restaurant = mock(Restaurant.class);
        restaurantLocation = location("24.520000", "81.290000");
        when(restaurant.getLocation()).thenReturn(restaurantLocation);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(orders.findForDeliveryTrackingByIdAndCustomerId(ORDER_ID, CUSTOMER_ID)).thenReturn(Optional.of(order));

        assignment = mock(DeliveryAssignment.class);
        when(assignment.getStatus()).thenReturn("PICKED_UP");
        when(assignments.findFirstByOrder_IdOrderByIdDesc(ORDER_ID)).thenReturn(Optional.of(assignment));
        var partner = mock(com.fooddelivery.entity.DeliveryPartner.class);
        partnerLocation = location("24.525000", "81.295000");
        when(partner.getCurrentLocation()).thenReturn(partnerLocation);
        when(partner.getLocationUpdatedAt()).thenReturn(NOW.minusSeconds(2));
        when(assignment.getPartner()).thenReturn(partner);
    }

    @Test void customerGetsOwnActiveTrackingAndValidatedRoute() {
        RoadRoute route = new RoadRoute(4200, 900,
                Map.of("type", "LineString", "coordinates", List.of(List.of(81.295, 24.525), List.of(81.3, 24.53))));
        when(routing.route(any(GeoPoint.class), any(GeoPoint.class))).thenReturn(route);
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertTrue(result.trackingAvailable());
        assertEquals("PICKED_UP", result.assignmentStatus());
        assertNotNull(result.restaurant());
        assertNotNull(result.destination());
        assertNotNull(result.deliveryPartner());
        assertTrue(result.partnerLocationFresh());
        assertEquals(4200, result.route().distanceMeters());
        assertEquals("LineString", result.route().geometry().get("type"));
        verify(routing).route(any(GeoPoint.class), any(GeoPoint.class));
    }

    @Test void anotherCustomersOrderIsHiddenAsNotFound() {
        when(orders.findForDeliveryTrackingByIdAndCustomerId(ORDER_ID, CUSTOMER_ID)).thenReturn(Optional.empty());
        ApiException error = assertThrows(ApiException.class, () -> service.getTracking(ORDER_ID, principal("CUSTOMER")));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verifyNoInteractions(assignments, routing);
    }

    @Test void missingAssignmentReturnsStatusWithoutCallingRouter() {
        when(assignments.findFirstByOrder_IdOrderByIdDesc(ORDER_ID)).thenReturn(Optional.empty());
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertEquals("NO_ASSIGNMENT", result.trackingStatus());
        assertFalse(result.trackingAvailable());
        assertNull(result.deliveryPartner());
        verifyNoInteractions(routing);
    }

    @Test void missingRestaurantCoordinatesAreReportedWithoutInventingPoint() {
        when(order.getRestaurant().getLocation()).thenReturn(null);
        when(routing.route(any(), any())).thenReturn(route());
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertNull(result.restaurant());
        assertNotNull(result.destination());
    }

    @Test void missingCustomerCoordinatesAreReportedWithoutCallingRouter() {
        when(order.getAddressSnapshot()).thenReturn(Map.of("label", "Home", "line1", "Private line", "city", "Town", "pincode", "12345"));
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertNull(result.destination());
        assertEquals("DESTINATION_COORDINATES_MISSING", result.route().status());
        verifyNoInteractions(routing);
    }

    @Test void missingPartnerCoordinatesAreReportedWithoutCallingRouter() {
        when(assignment.getPartner().getCurrentLocation()).thenReturn(null);
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertNull(result.deliveryPartner());
        assertEquals("PARTNER_COORDINATES_MISSING", result.route().status());
        verifyNoInteractions(routing);
    }

    @Test void stalePartnerLocationIsVisibleButDoesNotGetPresentedAsCurrentRoute() {
        when(assignment.getPartner().getLocationUpdatedAt()).thenReturn(NOW.minusMinutes(10));
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertNotNull(result.deliveryPartner());
        assertFalse(result.partnerLocationFresh());
        assertEquals("PARTNER_LOCATION_STALE", result.route().status());
        verifyNoInteractions(routing);
    }

    @Test void unavailableRouterDoesNotHideStatusOrLatestPartnerLocation() {
        when(routing.route(any(), any())).thenThrow(new RoutingUnavailableException("offline"));
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertEquals("OUT_FOR_DELIVERY", result.orderStatus());
        assertNotNull(result.deliveryPartner());
        assertEquals("ROUTE_UNAVAILABLE", result.route().status());
        assertNull(result.route().geometry());
    }

    @Test void customerTrackingMarksDemonstrationLocationAsSimulated() {
        DeliverySimulationTracking simulation = mock(DeliverySimulationTracking.class);
        when(assignment.getId()).thenReturn(777L);
        when(simulation.advanceForTracking(anyLong(), anyString(), anyString())).thenReturn(true);
        when(simulation.isSimulated(anyLong())).thenReturn(true);
        when(simulation.routeForTracking(anyLong())).thenReturn(new com.fooddelivery.dto.tracking.TrackingRouteResponse(
                "SIMULATED_ROUTE", Map.of("type", "LineString", "coordinates", List.of(List.of(81.29, 24.52), List.of(81.3, 24.53))),
                3000.0, 600.0, NOW));
        when(simulation.positionForTracking(777L)).thenReturn(new com.fooddelivery.service.delivery.SimulatedPosition(
                new com.fooddelivery.dto.tracking.TrackingCoordinate(new BigDecimal("24.527000"), new BigDecimal("81.297000")),
                NOW, 70));
        var simulatedService = new CustomerDeliveryTrackingService(orders, assignments, users,
                new DeliveryPartnerProperties(), routing, Clock.fixed(Instant.parse("2026-10-31T12:00:00Z"), ZoneId.of("UTC")), simulation);
        CustomerDeliveryTrackingResponse result = simulatedService.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertEquals("SIMULATED", result.locationSource());
        assertEquals("SIMULATED_ROUTE", result.route().status());
        assertEquals(new BigDecimal("24.527000"), result.deliveryPartner().latitude());
        verify(simulation).advanceForTracking(assignment.getId(), "PICKED_UP", "OUT_FOR_DELIVERY");
    }

    @Test void completedDeliveryDoesNotExposePartnerLocationOrCallRouter() {
        when(order.getStatus()).thenReturn("DELIVERED");
        when(assignment.getStatus()).thenReturn("COMPLETED");
        CustomerDeliveryTrackingResponse result = service.getTracking(ORDER_ID, principal("CUSTOMER"));
        assertFalse(result.trackingAvailable());
        assertEquals("DELIVERY_COMPLETED", result.trackingStatus());
        assertNull(result.deliveryPartner());
        verifyNoInteractions(routing);
    }

    @Test void wrongRoleAndMissingAuthenticationAreRejected() {
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                () -> service.getTracking(ORDER_ID, principal("RESTAURANT"))).getStatus());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiException.class,
                () -> service.getTracking(ORDER_ID, null)).getStatus());
        verifyNoInteractions(orders, assignments, routing);
    }

    private static RoadRoute route() {
        return new RoadRoute(4200, 900, Map.of("type", "LineString", "coordinates", List.of(List.of(81.29, 24.52), List.of(81.3, 24.53))));
    }
    private static Location location(String lat, String lon) {
        Location location = mock(Location.class);
        when(location.getLatitude()).thenReturn(new BigDecimal(lat));
        when(location.getLongitude()).thenReturn(new BigDecimal(lon));
        return location;
    }
    private static AuthenticatedUser principal(String roleName) {
        Role role = mock(Role.class); when(role.getName()).thenReturn(roleName);
        User user = mock(User.class); when(user.getId()).thenReturn(CUSTOMER_ID);
        when(user.getEmail()).thenReturn("customer@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }
}
