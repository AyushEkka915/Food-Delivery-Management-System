package com.fooddelivery.controller;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.tracking.CustomerDeliveryTrackingResponse;
import com.fooddelivery.dto.tracking.TrackingRouteResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.CustomerDeliveryTrackingService;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CustomerDeliveryTrackingController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, CustomerDeliveryTrackingControllerTest.CookieTestConfiguration.class})
class CustomerDeliveryTrackingControllerTest {
    @Autowired private MockMvc mockMvc;
    @MockitoBean private CustomerDeliveryTrackingService trackingService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test void authenticatedCustomerCanReadTrackingForRequestedOrder() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");
        when(trackingService.getTracking(501L, principal)).thenReturn(
                new CustomerDeliveryTrackingResponse(501L, "OUT_FOR_DELIVERY", "PICKED_UP", true, "ACTIVE",
                        null, null, null, null, false, "MANUAL",
                        new TrackingRouteResponse("DESTINATION_COORDINATES_MISSING", null, null, null, null)));
        mockMvc.perform(get("/api/v1/orders/501/delivery-tracking").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(501))
                .andExpect(jsonPath("$.data.orderStatus").value("OUT_FOR_DELIVERY"))
                .andExpect(jsonPath("$.data.route.status").value("DESTINATION_COORDINATES_MISSING"));
        verify(trackingService).getTracking(501L, principal);
    }

    @Test void unauthenticatedAndWrongRoleRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/orders/501/delivery-tracking")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/orders/501/delivery-tracking").with(user(principal(9L, "RESTAURANT"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(trackingService);
    }

    private static AuthenticatedUser principal(Long userId, String roleName) {
        Role role = org.mockito.Mockito.mock(Role.class); when(role.getName()).thenReturn(roleName);
        User user = org.mockito.Mockito.mock(User.class); when(user.getId()).thenReturn(userId);
        when(user.getEmail()).thenReturn("tracking@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
