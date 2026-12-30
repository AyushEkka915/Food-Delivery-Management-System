package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.delivery.ManagerDeliveryOfferResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.security.RestaurantApprovalGuard;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.service.delivery.ManagerDeliveryDispatchService;
import jakarta.servlet.http.Cookie;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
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

@WebMvcTest(DeliveryDispatchController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, RestaurantApprovalGuard.class,
        DeliveryDispatchControllerTest.CookieTestConfiguration.class})
class DeliveryDispatchControllerTest {
    private static final String PATH = "/api/v1/restaurants/me/orders/700/delivery-offers";

    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private ManagerDeliveryDispatchService dispatchService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;
    @MockitoBean private RestaurantRepository restaurantRepository;

    @BeforeEach
    void approvedRestaurantForExistingRoleTests() {
        when(restaurantRepository.existsByOwner_IdAndStatus(any(Long.class), eq(RestaurantStatus.APPROVED)))
                .thenReturn(true);
    }

    @Test
    void restaurantManagerCanCreatePrivateOffer() throws Exception {
        AuthenticatedUser manager = principal(41L, "RESTAURANT");
        when(dispatchService.createManagerOffer(eq(700L), eq(72L), any(AuthenticatedUser.class)))
                .thenReturn(response());

        mockMvc.perform(withCsrf(post(PATH).with(user(manager)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryPartnerId\":72}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.assignmentId").value(501))
                .andExpect(jsonPath("$.data.orderId").value(700))
                .andExpect(jsonPath("$.data.deliveryPartnerId").value(72))
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.attemptNo").value(1))
                .andExpect(jsonPath("$.data.responseDeadlineAt").exists())
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist());

        verify(dispatchService).createManagerOffer(700L, 72L, manager);
    }

    @Test
    void customerAndDeliveryPartnerCannotCreatePrivateOffers() throws Exception {
        for (String role : Set.of("CUSTOMER", "DELIVERY_PARTNER", "ADMIN")) {
            mockMvc.perform(withCsrf(post(PATH).with(user(principal(41L, role)))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryPartnerId\":72}")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        verify(dispatchService, never()).createManagerOffer(any(), any(), any());
    }

    @Test
    void unauthenticatedOrCsrfMissingRequestsAreRejected() throws Exception {
        mockMvc.perform(withCsrf(post(PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryPartnerId\":72}")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(PATH).with(user(principal(41L, "RESTAURANT")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryPartnerId\":72}"))
                .andExpect(status().isForbidden());
        verify(dispatchService, never()).createManagerOffer(any(), any(), any());
    }

    @Test
    void requestRequiresPositiveDeliveryPartnerId() throws Exception {
        mockMvc.perform(withCsrf(post(PATH).with(user(principal(41L, "RESTAURANT")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"deliveryPartnerId\":0}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        verify(dispatchService, never()).createManagerOffer(any(), any(), any());
    }

    @Test
    void invalidOrderPathIdUsesTheStandardApiError() throws Exception {
        mockMvc.perform(withCsrf(post("/api/v1/restaurants/me/orders/nope/delivery-offers")
                        .with(user(principal(41L, "RESTAURANT"))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryPartnerId\":72}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ORDER_ID"));
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        MockHttpServletRequest csrfRequest = new MockHttpServletRequest();
        MockHttpServletResponse csrfResponse = new MockHttpServletResponse();
        CsrfToken token = csrfTokenRepository.generateToken(csrfRequest);
        csrfTokenRepository.saveToken(token, csrfRequest, csrfResponse);
        Cookie cookie = csrfResponse.getCookie("XSRF-TOKEN");
        return request.cookie(cookie).header(token.getHeaderName(), token.getToken());
    }

    private static AuthenticatedUser principal(Long id, String roleName) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(roleName);
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getEmail()).thenReturn("manager@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private static ManagerDeliveryOfferResponse response() {
        return new ManagerDeliveryOfferResponse(501L, 700L, 72L, "ASSIGNED", 1,
                LocalDateTime.of(2026, 6, 10, 15, 32), LocalDateTime.of(2026, 6, 10, 15, 30));
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
