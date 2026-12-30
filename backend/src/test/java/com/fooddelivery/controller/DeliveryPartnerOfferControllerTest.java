package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.delivery.DeliveryPartnerOfferResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.delivery.DeliveryPartnerOfferService;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(DeliveryPartnerOfferController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, DeliveryPartnerOfferControllerTest.CookieTestConfiguration.class})
class DeliveryPartnerOfferControllerTest {
    private static final String ROOT = "/api/v1/delivery-partners/me/offers";
    private static final long OFFER_ID = 903L;

    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private DeliveryPartnerOfferService offerService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void partnerCanListOnlyServiceProvidedOffers() throws Exception {
        DeliveryPartnerOfferResponse offer = response("ASSIGNED");
        PageResponse<DeliveryPartnerOfferResponse> page = new PageResponse<>(List.of(offer), 0, 20, 1, 1,
                true, true, false, false);
        when(offerService.listMyOffers(eq(0), eq(20), any(AuthenticatedUser.class))).thenReturn(page);
        mockMvc.perform(get(ROOT).with(user(principal("DELIVERY_PARTNER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].assignmentId").value(OFFER_ID))
                .andExpect(jsonPath("$.data.content[0].status").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.content[0].customerPhone").doesNotExist());
    }

    @Test
    void partnerCanAcceptOwnOffer() throws Exception {
        when(offerService.accept(eq(OFFER_ID), any(AuthenticatedUser.class))).thenReturn(response("ACCEPTED"));
        mockMvc.perform(withCsrf(post(ROOT + "/" + OFFER_ID + "/accept")
                        .with(user(principal("DELIVERY_PARTNER")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));
        verify(offerService).accept(eq(OFFER_ID), any(AuthenticatedUser.class));
    }

    @Test
    void partnerCanDeclineWithOptionalReason() throws Exception {
        when(offerService.decline(eq(OFFER_ID), eq("traffic"), any(AuthenticatedUser.class)))
                .thenReturn(response("DECLINED"));
        mockMvc.perform(withCsrf(post(ROOT + "/" + OFFER_ID + "/decline")
                        .with(user(principal("DELIVERY_PARTNER"))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"traffic\"}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DECLINED"));

        when(offerService.decline(eq(OFFER_ID), eq(null), any(AuthenticatedUser.class)))
                .thenReturn(response("DECLINED"));
        mockMvc.perform(withCsrf(post(ROOT + "/" + OFFER_ID + "/decline")
                        .with(user(principal("DELIVERY_PARTNER")))))
                .andExpect(status().isOk());
    }

    @Test
    void wrongRoleAndUnauthenticatedRequestsAreRejected() throws Exception {
        for (String role : List.of("CUSTOMER", "RESTAURANT", "ADMIN")) {
            mockMvc.perform(get(ROOT).with(user(principal(role))))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        verify(offerService, never()).listMyOffers(any(Integer.class), any(Integer.class), any());
    }

    @Test
    void postActionsRequireCsrfAndDeclineReasonLengthIsValidated() throws Exception {
        mockMvc.perform(post(ROOT + "/" + OFFER_ID + "/accept")
                        .with(user(principal("DELIVERY_PARTNER"))))
                .andExpect(status().isForbidden());
        String tooLong = "x".repeat(256);
        mockMvc.perform(withCsrf(post(ROOT + "/" + OFFER_ID + "/decline")
                        .with(user(principal("DELIVERY_PARTNER"))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"" + tooLong + "\"}")))
                .andExpect(status().isBadRequest());
        verify(offerService, never()).decline(eq(OFFER_ID), eq(tooLong), any());
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
        MockHttpServletRequest csrfRequest = new MockHttpServletRequest();
        MockHttpServletResponse csrfResponse = new MockHttpServletResponse();
        CsrfToken token = csrfTokenRepository.generateToken(csrfRequest);
        csrfTokenRepository.saveToken(token, csrfRequest, csrfResponse);
        Cookie cookie = csrfResponse.getCookie("XSRF-TOKEN");
        return request.cookie(cookie).header(token.getHeaderName(), token.getToken());
    }

    private static AuthenticatedUser principal(String roleName) {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn(roleName);
        User user = org.mockito.Mockito.mock(User.class);
        when(user.getId()).thenReturn(904L);
        when(user.getEmail()).thenReturn("partner@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private static DeliveryPartnerOfferResponse response(String status) {
        return new DeliveryPartnerOfferResponse(OFFER_ID, 905L, status, 1,
                LocalDateTime.of(2026, 11, 2, 15, 28), LocalDateTime.of(2026, 11, 2, 15, 30),
                "ACCEPTED".equals(status) ? LocalDateTime.of(2026, 11, 2, 15, 29) : null,
                "DECLINED".equals(status) ? LocalDateTime.of(2026, 11, 2, 15, 29) : null);
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
