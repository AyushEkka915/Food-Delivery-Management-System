package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.delivery.OpenPoolDiscoveryResponse;
import com.fooddelivery.dto.delivery.OpenPoolOrderResponse;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.delivery.OpenPoolDiscoveryService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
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

@WebMvcTest(OpenPoolDiscoveryController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, OpenPoolDiscoveryControllerTest.CookieTestConfiguration.class})
class OpenPoolDiscoveryControllerTest {
    @Autowired private MockMvc mockMvc;
    @MockitoBean private OpenPoolDiscoveryService discoveryService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void deliveryPartnerReceivesOnlyPrivacySafeDiscoveryProjection() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        OpenPoolDiscoveryResponse response = new OpenPoolDiscoveryResponse(List.of(new OpenPoolOrderResponse(101L,
                new BigDecimal("1.250"), new BigDecimal("3.00"), LocalDateTime.of(2026, 11, 3, 15, 0),
                LocalDateTime.of(2026, 11, 3, 15, 30))), 0, 20, true, "next-token");
        when(discoveryService.discover(0, 20, null, principal)).thenReturn(response);

        mockMvc.perform(get("/api/v1/delivery-partners/me/open-orders").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].poolEntryId").value(101))
                .andExpect(jsonPath("$.data.content[0].distanceKm").value(1.250))
                .andExpect(jsonPath("$.data.content[0].customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].address").doesNotExist());
        verify(discoveryService).discover(0, 20, null, principal);
    }

    @Test
    void continuationAndRestartParametersArePassedWithoutClientSuppliedPartnerIdentity() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        when(discoveryService.discover(2, 10, "signed-token", principal)).thenReturn(
                new OpenPoolDiscoveryResponse(List.of(), 2, 10, false, null));

        mockMvc.perform(get("/api/v1/delivery-partners/me/open-orders").param("page", "2")
                        .param("size", "10").param("continuationToken", "signed-token").with(user(principal)))
                .andExpect(status().isOk());
        verify(discoveryService).discover(2, 10, "signed-token", principal);
    }

    @Test
    void unauthenticatedWrongRoleAndInvalidPaginationAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/delivery-partners/me/open-orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/delivery-partners/me/open-orders").with(user(principal("CUSTOMER"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/delivery-partners/me/open-orders").param("page", "nope")
                        .with(user(principal("DELIVERY_PARTNER"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        verify(discoveryService, never()).discover(any(Integer.class), any(Integer.class), any(), any());
    }

    private static AuthenticatedUser principal(String roleName) {
        com.fooddelivery.entity.Role role = org.mockito.Mockito.mock(com.fooddelivery.entity.Role.class);
        when(role.getName()).thenReturn(roleName);
        com.fooddelivery.entity.User user = org.mockito.Mockito.mock(com.fooddelivery.entity.User.class);
        when(user.getId()).thenReturn(700L);
        when(user.getEmail()).thenReturn("delivery@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
