package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.delivery.DeliveryPartnerAvailabilityRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerLocationRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerPresenceResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.delivery.DeliveryPartnerPresenceService;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(DeliveryPartnerPresenceController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, DeliveryPartnerPresenceControllerTest.CookieConfig.class})
class DeliveryPartnerPresenceControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfRepository;
    @MockitoBean private DeliveryPartnerPresenceService service;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void partnerCanReadPresenceAndUpdateLocationAndAvailability() throws Exception {
        var response = new DeliveryPartnerPresenceResponse("APPROVED", true, true,
                new BigDecimal("27.1"), new BigDecimal("78.0"), LocalDateTime.now(), true);
        when(service.get(any())).thenReturn(response);
        when(service.updateLocation(any(DeliveryPartnerLocationRequest.class), any())).thenReturn(response);
        when(service.updateAvailability(any(DeliveryPartnerAvailabilityRequest.class), any())).thenReturn(response);
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");

        mockMvc.perform(get("/api/v1/delivery-partners/me/presence").with(user(principal)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.available").value(true));
        mockMvc.perform(withCsrf(put("/api/v1/delivery-partners/me/presence/location").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":27.1,\"longitude\":78.0}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.locationSet").value(true));
        mockMvc.perform(withCsrf(patch("/api/v1/delivery-partners/me/presence/availability").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"available\":true}")))
                .andExpect(status().isOk());
    }

    @Test
    void nonPartnerAndInvalidCoordinatesAreRejected() throws Exception {
        String location = "/api/v1/delivery-partners/me/presence/location";
        mockMvc.perform(withCsrf(put(location).with(user(principal("CUSTOMER")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":0,\"longitude\":0}")))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(put(location).with(user(principal("DELIVERY_PARTNER")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":91,\"longitude\":0}")))
                .andExpect(status().isBadRequest());
        verify(service, never()).updateLocation(any(), any());
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        MockHttpServletRequest csrfRequest = new MockHttpServletRequest();
        MockHttpServletResponse csrfResponse = new MockHttpServletResponse();
        CsrfToken token = csrfRepository.generateToken(csrfRequest);
        csrfRepository.saveToken(token, csrfRequest, csrfResponse);
        Cookie cookie = csrfResponse.getCookie("XSRF-TOKEN");
        return request.cookie(cookie).header(token.getHeaderName(), token.getToken());
    }

    private static AuthenticatedUser principal(String roleName) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(roleName);
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(10L);
        when(user.getEmail()).thenReturn("partner@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    @TestConfiguration
    static class CookieConfig {
        @Bean RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
