package com.fooddelivery.controller;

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
import com.fooddelivery.dto.delivery.DeliveryPickupResponse;
import com.fooddelivery.dto.delivery.DeliveryCompletionResponse;
import com.fooddelivery.dto.delivery.DeliveryFailureResponse;
import com.fooddelivery.dto.delivery.DeliveryFailureRequest;
import com.fooddelivery.dto.delivery.DeliveryContactAttemptRequest;
import com.fooddelivery.dto.delivery.DeliveryStartResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.DeliveryFailureClassification;
import com.fooddelivery.entity.DeliveryContactMethod;
import com.fooddelivery.entity.DeliveryContactOutcome;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.delivery.DeliveryPartnerLifecycleService;
import jakarta.servlet.http.Cookie;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(DeliveryPartnerLifecycleController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, DeliveryPartnerLifecycleControllerTest.CookieTestConfiguration.class})
class DeliveryPartnerLifecycleControllerTest {
    private static final String ROUTE = "/api/v1/delivery-partners/me/assignments/704/pickup";

    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private DeliveryPartnerLifecycleService lifecycleService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void pickupUsesAuthenticatedPrincipalAndReturnsMinimalConfirmation() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        when(lifecycleService.confirmPickup(704L, principal)).thenReturn(
                new DeliveryPickupResponse(704L, 703L, "PICKED_UP", "PICKED_UP",
                        LocalDateTime.of(2026, 11, 3, 15, 30)));

        mockMvc.perform(withCsrf(post(ROUTE).with(user(principal)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partnerId\":999,\"userId\":999}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignmentId").value(704))
                .andExpect(jsonPath("$.data.orderStatus").value("PICKED_UP"))
                .andExpect(jsonPath("$.data.pickedUpAt").exists())
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.address").doesNotExist());
        verify(lifecycleService).confirmPickup(704L, principal);
    }

    @Test
    void rejectsUnauthenticatedWrongRoleAndInvalidAssignmentId() throws Exception {
        mockMvc.perform(withCsrf(post(ROUTE))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post(ROUTE).with(user(principal("CUSTOMER")))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/assignments/nope/pickup")
                        .with(user(principal("DELIVERY_PARTNER")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ASSIGNMENT_ID"));
        verify(lifecycleService, never()).confirmPickup(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void startDeliveryUsesAuthenticatedPrincipalAndReturnsMinimalResponse() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        LocalDateTime startedAt = LocalDateTime.of(2026, 11, 3, 15, 30);
        when(lifecycleService.startDelivery(704L, principal)).thenReturn(
                new DeliveryStartResponse(704L, 703L, "PICKED_UP", "OUT_FOR_DELIVERY", startedAt));

        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/assignments/704/start-delivery")
                        .with(user(principal)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partnerId\":999,\"userId\":999}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignmentId").value(704))
                .andExpect(jsonPath("$.data.orderStatus").value("OUT_FOR_DELIVERY"))
                .andExpect(jsonPath("$.data.assignmentStatus").value("PICKED_UP"))
                .andExpect(jsonPath("$.data.startedAt").exists())
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.address").doesNotExist());
        verify(lifecycleService).startDelivery(704L, principal);
    }

    @Test
    void startDeliveryRejectsUnauthenticatedAndWrongRole() throws Exception {
        String route = "/api/v1/delivery-partners/me/assignments/704/start-delivery";
        mockMvc.perform(withCsrf(post(route))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post(route).with(user(principal("CUSTOMER")))))
                .andExpect(status().isForbidden());
        verify(lifecycleService, never()).startDelivery(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void completionUsesAuthenticatedPrincipalAndReturnsOnlyCompletionFields() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        LocalDateTime completedAt = LocalDateTime.of(2026, 11, 3, 15, 40);
        when(lifecycleService.completeDelivery(704L, principal)).thenReturn(
                new DeliveryCompletionResponse(704L, 703L, "COMPLETED", "DELIVERED", "PAID", completedAt));

        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/assignments/704/complete")
                        .with(user(principal)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partnerId\":999,\"userId\":999}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignmentId").value(704))
                .andExpect(jsonPath("$.data.orderId").value(703))
                .andExpect(jsonPath("$.data.assignmentStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.data.orderStatus").value("DELIVERED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.data.completedAt").exists())
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.address").doesNotExist());
        verify(lifecycleService).completeDelivery(704L, principal);
    }

    @Test
    void completionRejectsUnauthenticatedWrongRoleAndInvalidAssignmentId() throws Exception {
        String route = "/api/v1/delivery-partners/me/assignments/704/complete";
        mockMvc.perform(withCsrf(post(route))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post(route).with(user(principal("CUSTOMER")))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/assignments/nope/complete")
                        .with(user(principal("DELIVERY_PARTNER")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ASSIGNMENT_ID"));
        verify(lifecycleService, never()).completeDelivery(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void failureUsesAuthenticatedPrincipalAndReturnsMinimalResponse() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        LocalDateTime failedAt = LocalDateTime.of(2026, 11, 3, 15, 40);
        DeliveryFailureRequest request = failureRequest("Vehicle breakdown");
        when(lifecycleService.reportDeliveryFailure(704L, request, principal)).thenReturn(
                new DeliveryFailureResponse(704L, 703L, "DELIVERY_FAILED", "DELIVERY_FAILED", "VOID", failedAt));

        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/assignments/704/fail")
                        .with(user(principal)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Vehicle breakdown\",\"classification\":\"DELIVERY_INTERRUPTED\","
                                + "\"contactAttempts\":[{\"method\":\"PHONE_CALL\",\"outcome\":\"NO_ANSWER\"}],"
                                + "\"partnerId\":999,\"userId\":999}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignmentId").value(704))
                .andExpect(jsonPath("$.data.orderId").value(703))
                .andExpect(jsonPath("$.data.assignmentStatus").value("DELIVERY_FAILED"))
                .andExpect(jsonPath("$.data.orderStatus").value("DELIVERY_FAILED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("VOID"))
                .andExpect(jsonPath("$.data.failedAt").exists())
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.address").doesNotExist());
        verify(lifecycleService).reportDeliveryFailure(704L, request, principal);
    }

    @Test
    void failureRequiresReasonAndRejectsUnauthorizedRequests() throws Exception {
        String route = "/api/v1/delivery-partners/me/assignments/704/fail";
        mockMvc.perform(withCsrf(post(route))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post(route).with(user(principal("CUSTOMER")))
                        .contentType(MediaType.APPLICATION_JSON).content(failureBody("not authorized"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post(route).with(user(principal("DELIVERY_PARTNER")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(withCsrf(post(route).with(user(principal("DELIVERY_PARTNER")))
                        .contentType(MediaType.APPLICATION_JSON).content(failureBody("   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(withCsrf(post(route).with(user(principal("DELIVERY_PARTNER")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failureBody("x".repeat(256)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        AuthenticatedUser deliveryPartner = principal("DELIVERY_PARTNER");
        DeliveryFailureRequest request = failureRequest("Vehicle breakdown");
        when(lifecycleService.reportDeliveryFailure(704L, request, deliveryPartner))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DELIVERY_FAILURE_REASON",
                        "A nonblank failure reason of at most 255 characters is required"));
        mockMvc.perform(withCsrf(post(route).with(user(deliveryPartner))
                        .contentType(MediaType.APPLICATION_JSON).content(failureBody("Vehicle breakdown"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DELIVERY_FAILURE_REASON"));
        verify(lifecycleService).reportDeliveryFailure(704L, request, deliveryPartner);
    }

    private static DeliveryFailureRequest failureRequest(String reason) {
        return new DeliveryFailureRequest(reason, DeliveryFailureClassification.DELIVERY_INTERRUPTED, null,
                List.of(new DeliveryContactAttemptRequest(DeliveryContactMethod.PHONE_CALL,
                        DeliveryContactOutcome.NO_ANSWER, null)));
    }

    private static String failureBody(String reason) {
        return "{\"reason\":\"" + reason + "\",\"classification\":\"DELIVERY_INTERRUPTED\","
                + "\"contactAttempts\":[{\"method\":\"PHONE_CALL\",\"outcome\":\"NO_ANSWER\"}]}";
    }

    private static AuthenticatedUser principal(String roleName) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(roleName);
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(710L);
        when(user.getEmail()).thenReturn("partner@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        MockHttpServletRequest csrfRequest = new MockHttpServletRequest();
        MockHttpServletResponse csrfResponse = new MockHttpServletResponse();
        CsrfToken token = csrfTokenRepository.generateToken(csrfRequest);
        csrfTokenRepository.saveToken(token, csrfRequest, csrfResponse);
        Cookie cookie = csrfResponse.getCookie("XSRF-TOKEN");
        return request.cookie(cookie).header(token.getHeaderName(), token.getToken());
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
