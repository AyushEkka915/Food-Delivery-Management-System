package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.service.routing.OsrmRoutingService;
import com.fooddelivery.service.routing.RoadRoute;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;

class DeliverySimulationServiceTest {
    @Test void disabledByDefaultRejectsWithoutRepositoryOrRoutingAccess() {
        DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
        var guard = mock(DeliverySimulationAssignmentGuard.class);
        var routing = mock(OsrmRoutingService.class);
        var service = new DeliverySimulationService(false, 20, assignments, guard, routing,
                Clock.systemUTC());
        ApiException failure = assertThrows(ApiException.class, () -> service.start(8, partnerPrincipal(4)));
        assertEquals(HttpStatus.FORBIDDEN, failure.getStatus());
        verifyNoInteractions(assignments, guard, routing);
    }

    @Test void simulationBeansAreRestrictedToSeedlessDemoProfile() {
        assertArrayEquals(new String[] {"seedless-demo"},
                DeliverySimulationService.class.getAnnotation(Profile.class).value());
        assertArrayEquals(new String[] {"seedless-demo"},
                com.fooddelivery.controller.DeliverySimulationController.class.getAnnotation(Profile.class).value());
    }

    @Test void startPauseResumeAndRouteProgressUseOsrmGeometryAndStopAtTerminalState() {
        MutableClock clock = new MutableClock(Instant.parse("2026-10-31T12:00:00Z"));
        DeliveryAssignmentRepository assignments = mock(DeliveryAssignmentRepository.class);
        DeliverySimulationAssignmentGuard guard = mock(DeliverySimulationAssignmentGuard.class);
        OsrmRoutingService routing = mock(OsrmRoutingService.class);
        DeliveryAssignment assignment = mock(DeliveryAssignment.class);
        Order order = mock(Order.class);
        Restaurant restaurant = mock(Restaurant.class);
        Location restaurantLocation = mock(Location.class);
        DeliveryPartner partner = mock(DeliveryPartner.class);
        approveAssignment(assignment, partner);
        when(assignments.findForSimulationByIdAndPartnerUserId(8L, 4L)).thenReturn(java.util.Optional.of(assignment));
        when(assignment.getStatus()).thenReturn("ACCEPTED");
        when(assignment.getOrder()).thenReturn(order);
        when(order.getId()).thenReturn(12L);
        when(order.getStatus()).thenReturn("ASSIGNED");
        when(order.getRestaurant()).thenReturn(restaurant);
        when(restaurant.getLocation()).thenReturn(restaurantLocation);
        when(restaurantLocation.getLatitude()).thenReturn(new BigDecimal("24.520000"));
        when(restaurantLocation.getLongitude()).thenReturn(new BigDecimal("81.290000"));
        when(order.getAddressSnapshot()).thenReturn(Map.of("label", "Home", "line1", "Address", "city", "Town",
                "pincode", "12345", "latitude", new BigDecimal("24.530000"), "longitude", new BigDecimal("81.300000")));
        when(routing.route(any(), any())).thenReturn(new RoadRoute(1000, 60,
                Map.of("type", "LineString", "coordinates", List.of(List.of(81.29, 24.52), List.of(81.30, 24.53)))));

        DeliverySimulationService service = new DeliverySimulationService(true, 1, assignments, guard, routing, clock);
        var principal = partnerPrincipal(4);
        assertEquals("SIMULATED", service.start(8, principal).locationSource());
        clock.advanceSeconds(15);
        assertTrue(service.advanceForTracking(8, "ACCEPTED", "ASSIGNED"));
        assertEquals(25, service.status(8, principal).progressPercent());
        assertEquals("PAUSED", service.pause(8, principal).status());
        clock.advanceSeconds(20);
        assertEquals(25, service.status(8, principal).progressPercent());
        service.resume(8, principal);
        clock.advanceSeconds(45);
        assertTrue(service.advanceForTracking(8, "PICKED_UP", "OUT_FOR_DELIVERY"));
        assertEquals("ARRIVED", service.status(8, principal).status());
        assertFalse(service.advanceForTracking(8, "COMPLETED", "DELIVERED"));
        assertFalse(service.isSimulated(8));
        verify(routing).route(any(), any());
        verify(guard, atLeastOnce()).validate(eq(8L), eq(4L), any());
    }

    @Test void anotherPartnerCannotControlTheSimulation() {
        var service = new DeliverySimulationService(true, 20, mock(DeliveryAssignmentRepository.class),
                mock(DeliverySimulationAssignmentGuard.class), mock(OsrmRoutingService.class), Clock.systemUTC());
        ApiException failure = assertThrows(ApiException.class, () -> service.start(8, customerPrincipal(4)));
        assertEquals(HttpStatus.FORBIDDEN, failure.getStatus());
    }

    @Test void assignmentMustBelongToTheAuthenticatedPartnerAndAlreadyBeAccepted() {
        var assignments = mock(DeliveryAssignmentRepository.class);
        var guard = mock(DeliverySimulationAssignmentGuard.class);
        var routing = mock(OsrmRoutingService.class);
        when(assignments.findForSimulationByIdAndPartnerUserId(8L, 4L)).thenReturn(java.util.Optional.empty());
        var service = new DeliverySimulationService(true, 20, assignments, guard, routing, Clock.systemUTC());
        ApiException missing = assertThrows(ApiException.class, () -> service.start(8, partnerPrincipal(4)));
        assertEquals("DELIVERY_ASSIGNMENT_NOT_FOUND", missing.getCode());
        verifyNoInteractions(routing, guard);

        DeliveryAssignment assigned = mock(DeliveryAssignment.class);
        Order order = mock(Order.class);
        approveAssignment(assigned, mock(DeliveryPartner.class));
        when(assignments.findForSimulationByIdAndPartnerUserId(9L, 4L)).thenReturn(java.util.Optional.of(assigned));
        when(assigned.getStatus()).thenReturn("ASSIGNED");
        when(assigned.getOrder()).thenReturn(order);
        when(order.getStatus()).thenReturn("ASSIGNED");
        ApiException state = assertThrows(ApiException.class, () -> service.start(9, partnerPrincipal(4)));
        assertEquals("SIMULATION_ASSIGNMENT_NOT_ACCEPTED", state.getCode());
        verifyNoInteractions(routing);
    }

    private static AuthenticatedUser partnerPrincipal(long id) { return principal(id, "DELIVERY_PARTNER"); }
    private static AuthenticatedUser customerPrincipal(long id) { return principal(id, "CUSTOMER"); }
    private static AuthenticatedUser principal(long id, String roleName) {
        Role role = mock(Role.class); when(role.getName()).thenReturn(roleName);
        User user = mock(User.class); when(user.getId()).thenReturn(id); when(user.getEmail()).thenReturn("demo@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("not-a-real-secret"); when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }
    private static void approveAssignment(DeliveryAssignment assignment, DeliveryPartner partner) {
        User user = mock(User.class);
        when(user.getStatus()).thenReturn(com.fooddelivery.entity.enums.UserStatus.ACTIVE);
        when(partner.getStatus()).thenReturn("APPROVED");
        when(partner.getUser()).thenReturn(user);
        when(assignment.getPartner()).thenReturn(partner);
    }
    private static final class MutableClock extends Clock {
        private Instant instant; private MutableClock(Instant instant) { this.instant = instant; }
        void advanceSeconds(long seconds) { instant = instant.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
