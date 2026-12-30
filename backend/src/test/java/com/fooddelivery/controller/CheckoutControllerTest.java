package com.fooddelivery.controller;

import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.order.OrderItemResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.CheckoutService;
import com.fooddelivery.service.CheckoutService.CheckoutResult;
import jakarta.servlet.http.Cookie;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(CheckoutController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, CheckoutControllerTest.CookieTestConfiguration.class})
class CheckoutControllerTest {
    private static final String CHECKOUT_JSON = "{\"addressId\":123}";
    private static final String IDEMPOTENCY_KEY = "checkout-web-test-01";

    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private CheckoutService checkoutService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void newCheckoutReturnsCreatedAndUsesPrincipalAddressAndExactIdempotencyKey() throws Exception {
        AuthenticatedUser principal = principal(47L, "CUSTOMER");
        when(checkoutService.checkout(47L, 123L, IDEMPOTENCY_KEY))
                .thenReturn(new CheckoutResult(orderResponse(), false));

        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(501))
                .andExpect(jsonPath("$.data.paymentMethod").value("COD"))
                .andExpect(jsonPath("$.data.items[0].name").value("Paneer"));

        verify(checkoutService).checkout(47L, 123L, IDEMPOTENCY_KEY);
    }

    @Test
    void idempotentReplayReturnsOk() throws Exception {
        AuthenticatedUser principal = principal(47L, "CUSTOMER");
        when(checkoutService.checkout(47L, 123L, IDEMPOTENCY_KEY))
                .thenReturn(new CheckoutResult(orderResponse(), true));

        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(501));

        verify(checkoutService).checkout(47L, 123L, IDEMPOTENCY_KEY);
    }

    @Test
    void missingAndBlankIdempotencyKeysReturnBadRequest() throws Exception {
        AuthenticatedUser principal = principal(47L, "CUSTOMER");

        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", "  \t ")
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));

        verify(checkoutService, never()).checkout(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void missingOrNonpositiveAddressIdIsRejectedByRequestValidation() throws Exception {
        AuthenticatedUser principal = principal(47L, "CUSTOMER");
        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"addressId\":0}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        verify(checkoutService, never()).checkout(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout")
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void nonCustomerIsForbidden() throws Exception {
        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal(48L, "RESTAURANT")))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isForbidden());
    }

    @Test
    void serviceBusinessExceptionsUseTheStandardApiErrorHandler() throws Exception {
        AuthenticatedUser principal = principal(47L, "CUSTOMER");
        when(checkoutService.checkout(eq(47L), eq(123L), eq(IDEMPOTENCY_KEY)))
                .thenThrow(new ApiException(HttpStatus.CONFLICT, "CART_EMPTY", "The cart is empty"));

        mockMvc.perform(withCsrf(post("/api/v1/orders/checkout").with(user(principal))
                        .header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(CHECKOUT_JSON)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CART_EMPTY"))
                .andExpect(jsonPath("$.message").value("The cart is empty"));
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        MockHttpServletRequest csrfRequest = new MockHttpServletRequest();
        MockHttpServletResponse csrfResponse = new MockHttpServletResponse();
        CsrfToken token = csrfTokenRepository.generateToken(csrfRequest);
        csrfTokenRepository.saveToken(token, csrfRequest, csrfResponse);
        Cookie cookie = csrfResponse.getCookie("XSRF-TOKEN");
        assertNotNull(cookie);
        return request.cookie(cookie).header(token.getHeaderName(), token.getToken());
    }

    private static AuthenticatedUser principal(Long userId, String roleName) {
        com.fooddelivery.entity.Role role = org.mockito.Mockito.mock(com.fooddelivery.entity.Role.class);
        when(role.getName()).thenReturn(roleName);
        com.fooddelivery.entity.User user = org.mockito.Mockito.mock(com.fooddelivery.entity.User.class);
        when(user.getId()).thenReturn(userId);
        when(user.getEmail()).thenReturn("checkout@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private static OrderResponse orderResponse() {
        return new OrderResponse(501L, "order-test-501", "PLACED",
                new DeliveryAddressSnapshot("Home", "1 Test Avenue", null, "Delhi", "110001",
                        null, null, null, null),
                List.of(new OrderItemResponse(31L, "Paneer", new BigDecimal("12.50"), 2,
                        new BigDecimal("25.00"), null)),
                new BigDecimal("25.00"), new BigDecimal("0.00"), new BigDecimal("0.00"),
                new BigDecimal("0.00"), new BigDecimal("25.00"), "COD", "PENDING",
                LocalDateTime.parse("2026-06-10T17:30:00"));
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
