package com.fooddelivery.controller;

import static org.mockito.ArgumentMatchers.any;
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
import com.fooddelivery.dto.menu.FoodCategoryCreateRequest;
import com.fooddelivery.dto.menu.FoodCategoryResponse;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.admin.AdminFoodCategoryService;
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

@WebMvcTest(AdminFoodCategoryController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, AdminFoodCategoryControllerTest.CookieConfig.class})
class AdminFoodCategoryControllerTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfRepository;
    @MockitoBean private AdminFoodCategoryService service;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void adminCanCreateCategoryButCustomerCannot() throws Exception {
        when(service.create(any(FoodCategoryCreateRequest.class)))
                .thenReturn(new FoodCategoryResponse(4L, "Starters", 1));
        mockMvc.perform(withCsrf(post("/api/v1/admin/food-categories").with(user(principal("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Starters\",\"displayOrder\":1}")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.name").value("Starters"));
        mockMvc.perform(withCsrf(post("/api/v1/admin/food-categories").with(user(principal("CUSTOMER")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Other\",\"displayOrder\":2}")))
                .andExpect(status().isForbidden());
        verify(service).create(any(FoodCategoryCreateRequest.class));
    }

    @Test
    void anonymousAndInvalidRequestsAreRejectedBeforeService() throws Exception {
        String route = "/api/v1/admin/food-categories";
        mockMvc.perform(withCsrf(post(route).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Starters\",\"displayOrder\":1}")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post(route).with(user(principal("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}")))
                .andExpect(status().isBadRequest());
        verify(service, never()).create(any());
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
        when(user.getId()).thenReturn(9L);
        when(user.getEmail()).thenReturn("admin@example.test");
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
