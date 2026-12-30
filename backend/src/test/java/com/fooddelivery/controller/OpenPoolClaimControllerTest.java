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
import com.fooddelivery.dto.delivery.OpenPoolClaimResponse;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.delivery.OpenPoolClaimService;
import jakarta.servlet.http.Cookie;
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

@WebMvcTest(OpenPoolClaimController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, OpenPoolClaimControllerTest.CookieTestConfiguration.class})
class OpenPoolClaimControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private OpenPoolClaimService claimService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void deliveryPartnerClaimsPoolEntryUsingAuthenticatedPrincipal() throws Exception {
        AuthenticatedUser principal = principal("DELIVERY_PARTNER");
        when(claimService.claim(900L, principal)).thenReturn(
                new OpenPoolClaimResponse(900L, 800L, 1001L, 5, "ACCEPTED", LocalDateTime.of(2026, 11, 3, 15, 30)));

        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/open-orders/900/claim")
                        .with(user(principal)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"partnerId\":999,\"userId\":999}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.poolEntryId").value(900))
                .andExpect(jsonPath("$.data.assignmentId").value(1001))
                .andExpect(jsonPath("$.data.assignmentStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.customerPhone").doesNotExist())
                .andExpect(jsonPath("$.data.address").doesNotExist());
        verify(claimService).claim(900L, principal);
    }

    @Test
    void rejectsUnauthenticatedWrongRoleAndInvalidPoolId() throws Exception {
        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/open-orders/900/claim")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/open-orders/900/claim")
                        .with(user(principal("CUSTOMER")))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post("/api/v1/delivery-partners/me/open-orders/not-a-number/claim")
                        .with(user(principal("DELIVERY_PARTNER")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_POOL_ENTRY_ID"));
        verify(claimService, never()).claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private static AuthenticatedUser principal(String roleName) {
        com.fooddelivery.entity.Role role = org.mockito.Mockito.mock(com.fooddelivery.entity.Role.class);
        when(role.getName()).thenReturn(roleName);
        com.fooddelivery.entity.User user = org.mockito.Mockito.mock(com.fooddelivery.entity.User.class);
        when(user.getId()).thenReturn(71L);
        when(user.getEmail()).thenReturn("delivery@example.test");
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
