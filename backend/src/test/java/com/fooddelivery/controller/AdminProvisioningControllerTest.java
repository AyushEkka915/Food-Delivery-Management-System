package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.admin.AdminDeliveryPartnerSummaryResponse;
import com.fooddelivery.dto.admin.AdminProvisionedAccountResponse;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.admin.AdminAccountProvisioningService;
import com.fooddelivery.service.admin.AdminDeliveryPartnerService;
import jakarta.servlet.http.Cookie;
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

@WebMvcTest({AdminAccountController.class, AdminDeliveryPartnerController.class})
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, AdminProvisioningControllerTest.CookieTestConfiguration.class})
class AdminProvisioningControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private AdminAccountProvisioningService provisioningService;
    @MockitoBean private AdminDeliveryPartnerService deliveryPartnerService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void adminCanProvisionRestaurantAndDeliveryPartnerAccounts() throws Exception {
        when(provisioningService.createRestaurantAccount(any())).thenReturn(
                new AdminProvisionedAccountResponse(101L, "RESTAURANT", "ACTIVE", 201L, "PENDING"));
        when(provisioningService.createDeliveryPartnerAccount(any())).thenReturn(
                new AdminProvisionedAccountResponse(102L, "DELIVERY_PARTNER", "ACTIVE", 202L, "PENDING"));

        mockMvc.perform(withCsrf(post("/api/v1/admin/accounts/restaurants").with(user(principal("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantRequest())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.role").value("RESTAURANT"))
                .andExpect(jsonPath("$.data.profileStatus").value("PENDING"));
        mockMvc.perform(withCsrf(post("/api/v1/admin/accounts/delivery-partners").with(user(principal("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON).content(deliveryPartnerRequest())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.role").value("DELIVERY_PARTNER"))
                .andExpect(jsonPath("$.data.profileStatus").value("PENDING"));
    }

    @Test
    void adminCanReviewDeliveryPartnerAndOtherRolesAreRejected() throws Exception {
        when(deliveryPartnerService.updateStatus(org.mockito.ArgumentMatchers.eq(202L), any(), any()))
                .thenReturn(new AdminDeliveryPartnerSummaryResponse(202L, 102L, "Partner", "p@example.test",
                        "+919876543210", "BIKE", "MP17AB1234", "APPROVED", false));
        mockMvc.perform(withCsrf(patch("/api/v1/admin/delivery-partners/202/status")
                        .with(user(principal("ADMIN"))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));

        mockMvc.perform(get("/api/v1/admin/delivery-partners/pending").with(user(principal("CUSTOMER"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post("/api/v1/admin/accounts/delivery-partners")
                        .with(user(principal("DELIVERY_PARTNER"))).contentType(MediaType.APPLICATION_JSON)
                        .content(deliveryPartnerRequest())))
                .andExpect(status().isForbidden());
        verify(provisioningService, never()).createDeliveryPartnerAccount(any());
    }

    @Test
    void anonymousProvisioningIsRejected() throws Exception {
        mockMvc.perform(withCsrf(post("/api/v1/admin/accounts/restaurants")
                        .contentType(MediaType.APPLICATION_JSON).content(restaurantRequest())))
                .andExpect(status().isUnauthorized());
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
        var role = org.mockito.Mockito.mock(com.fooddelivery.entity.Role.class);
        when(role.getName()).thenReturn(roleName);
        var entity = org.mockito.Mockito.mock(com.fooddelivery.entity.User.class);
        when(entity.getId()).thenReturn(99L);
        when(entity.getEmail()).thenReturn("admin@example.test");
        when(entity.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(entity.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(entity);
    }

    private static String restaurantRequest() {
        return """
                {"name":"Owner","email":"owner@example.test","phone":"+919876543210","password":"SafePass123!",
                 "restaurant":{"name":"Meal House","phone":"+919876543210","addressLine":"Market Road",
                 "city":"Rewa","cuisine":"Indian"}}
                """;
    }

    private static String deliveryPartnerRequest() {
        return "{\"name\":\"Partner\",\"email\":\"partner@example.test\",\"phone\":\"+919876543211\","
                + "\"password\":\"SafePass123!\",\"vehicleType\":\"BIKE\",\"vehicleNumber\":\"MP17AB1234\"}";
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
