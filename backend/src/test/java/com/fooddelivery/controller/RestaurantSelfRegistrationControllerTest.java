package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.admin.AdminProvisionedAccountResponse;
import com.fooddelivery.dto.admin.AdminRestaurantAccountCreateRequest;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.admin.AdminAccountProvisioningService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.assertEquals;

@WebMvcTest(RestaurantSelfRegistrationController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, RestaurantSelfRegistrationControllerTest.CookieTestConfiguration.class})
class RestaurantSelfRegistrationControllerTest {
    @Autowired private MockMvc mockMvc;
    @MockitoBean private AdminAccountProvisioningService provisioningService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void unauthenticatedOwnerCanSubmitRestaurantApplication() throws Exception {
        when(provisioningService.createRestaurantAccount(any())).thenReturn(
                new AdminProvisionedAccountResponse(11L, "RESTAURANT", "ACTIVE", 12L, "PENDING"));
        mockMvc.perform(post("/api/v1/auth/register/restaurant").contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.restaurantId").value(12))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.message").value(org.hamcrest.Matchers.containsString("awaiting Admin approval")));
        ArgumentCaptor<AdminRestaurantAccountCreateRequest> request = ArgumentCaptor.forClass(
                AdminRestaurantAccountCreateRequest.class);
        verify(provisioningService).createRestaurantAccount(request.capture());
        assertEquals("Asha Owner", request.getValue().name());
        assertEquals("Rewa", request.getValue().restaurant().city());
    }

    @Test
    void invalidRestaurantRegistrationIsRejectedBeforeProvisioning() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register/restaurant").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerName\":\"\",\"email\":\"bad\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        verify(provisioningService, never()).createRestaurantAccount(any());
    }

    private static String validRequest() {
        return """
                {"ownerName":"Asha Owner","email":"asha@example.com","ownerPhone":"+919876543210",
                 "password":"SafePass123!","restaurantName":"Spice House","restaurantPhone":"+919876543211",
                 "addressLine":"Market Road","city":"Rewa","cuisine":"Indian"}
                """;
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
