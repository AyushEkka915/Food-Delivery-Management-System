package com.fooddelivery.controller;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.cart.AddCartItemRequest;
import com.fooddelivery.dto.cart.CartItemResponse;
import com.fooddelivery.dto.cart.CartResponse;
import com.fooddelivery.dto.cart.UpdateCartItemQuantityRequest;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.cart.CartService;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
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

@WebMvcTest(CartController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, CartControllerTest.CookieTestConfiguration.class})
class CartControllerTest {
    private static final String ADD_JSON = "{\"foodItemId\":31,\"quantity\":2}";
    private static final String UPDATE_JSON = "{\"quantity\":3}";

    @Autowired private MockMvc mockMvc;
    @Autowired private CookieCsrfTokenRepository csrfTokenRepository;
    @MockitoBean private CartService cartService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void customerCanUseAllEndpointsWithExpectedEnvelopesAndStatuses() throws Exception {
        AuthenticatedUser principal = principal(17L, "CUSTOMER");
        CartResponse cart = cartResponse();
        when(cartService.getCart(principal)).thenReturn(cart);
        when(cartService.addItem(any(AddCartItemRequest.class), org.mockito.ArgumentMatchers.same(principal)))
                .thenReturn(cart);
        when(cartService.updateItemQuantity(org.mockito.ArgumentMatchers.eq(31L),
                any(UpdateCartItemQuantityRequest.class), org.mockito.ArgumentMatchers.same(principal)))
                .thenReturn(cart);
        when(cartService.removeItem(31L, principal)).thenReturn(cart);
        when(cartService.clearCart(principal)).thenReturn(cart);

        mockMvc.perform(get("/api/v1/cart").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].foodItemId").value(31))
                .andExpect(jsonPath("$.data.items[0].itemSubtotal").value(25.00))
                .andExpect(jsonPath("$.data.items[0].available").value(false))
                .andExpect(jsonPath("$.data.items[0].unavailableReason").value("OUT_OF_STOCK"))
                .andExpect(jsonPath("$.data.subtotal").value(25.00));

        mockMvc.perform(withCsrf(post("/api/v1/cart/items").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON).content(ADD_JSON)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalItemCount").value(2));

        mockMvc.perform(withCsrf(patch("/api/v1/cart/items/31").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_JSON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.restaurant.id").value(29));

        mockMvc.perform(withCsrf(delete("/api/v1/cart/items/31").with(user(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Cart item removed"));

        mockMvc.perform(withCsrf(delete("/api/v1/cart").with(user(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Cart cleared"));

        verify(cartService).getCart(principal);
        verify(cartService).addItem(new AddCartItemRequest(31L, 2), principal);
        verify(cartService).updateItemQuantity(31L, new UpdateCartItemQuantityRequest(3), principal);
        verify(cartService).removeItem(31L, principal);
        verify(cartService).clearCart(principal);
    }

    @Test
    void unauthenticatedRequestsAreRejectedForAllEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/cart")).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content(ADD_JSON))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(patch("/api/v1/cart/items/31").contentType(MediaType.APPLICATION_JSON)
                .content(UPDATE_JSON))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(delete("/api/v1/cart/items/31"))).andExpect(status().isUnauthorized());
        mockMvc.perform(withCsrf(delete("/api/v1/cart"))).andExpect(status().isUnauthorized());

        verify(cartService, never()).getCart(any());
        verify(cartService, never()).clearCart(any());
    }

    @Test
    void nonCustomerCannotAccessCartEndpoints() throws Exception {
        AuthenticatedUser principal = principal(18L, "RESTAURANT");

        mockMvc.perform(get("/api/v1/cart").with(user(principal))).andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(post("/api/v1/cart/items").with(user(principal))
                .contentType(MediaType.APPLICATION_JSON).content(ADD_JSON))).andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(patch("/api/v1/cart/items/31").with(user(principal))
                .contentType(MediaType.APPLICATION_JSON).content(UPDATE_JSON))).andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(delete("/api/v1/cart/items/31").with(user(principal))))
                .andExpect(status().isForbidden());
        mockMvc.perform(withCsrf(delete("/api/v1/cart").with(user(principal))))
                .andExpect(status().isForbidden());

        verify(cartService, never()).getCart(any());
        verify(cartService, never()).addItem(any(), any());
        verify(cartService, never()).updateItemQuantity(any(), any(), any());
        verify(cartService, never()).removeItem(any(), any());
        verify(cartService, never()).clearCart(any());
    }

    @Test
    void requestValidationRejectsInvalidQuantitiesAndFoodItemId() throws Exception {
        AuthenticatedUser principal = principal(17L, "CUSTOMER");

        mockMvc.perform(withCsrf(post("/api/v1/cart/items").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"foodItemId\":31,\"quantity\":0}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(withCsrf(patch("/api/v1/cart/items/31").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":21}")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(withCsrf(post("/api/v1/cart/items").with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"foodItemId\":0,\"quantity\":1}")))
                .andExpect(status().isBadRequest());

        verify(cartService, never()).addItem(any(), any());
        verify(cartService, never()).updateItemQuantity(any(), any(), any());
    }

    @Test
    void pathVariableIsPassedToServiceForUpdateAndRemoval() throws Exception {
        AuthenticatedUser principal = principal(17L, "CUSTOMER");
        when(cartService.updateItemQuantity(org.mockito.ArgumentMatchers.eq(92L), any(),
                org.mockito.ArgumentMatchers.same(principal))).thenReturn(cartResponse());
        when(cartService.removeItem(92L, principal)).thenReturn(cartResponse());

        mockMvc.perform(withCsrf(patch("/api/v1/cart/items/92").with(user(principal))
                .contentType(MediaType.APPLICATION_JSON).content(UPDATE_JSON))).andExpect(status().isOk());
        mockMvc.perform(withCsrf(delete("/api/v1/cart/items/92").with(user(principal))))
                .andExpect(status().isOk());

        verify(cartService).updateItemQuantity(92L, new UpdateCartItemQuantityRequest(3), principal);
        verify(cartService).removeItem(92L, principal);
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
        when(user.getEmail()).thenReturn("customer@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    private static CartResponse cartResponse() {
        return new CartResponse(new CartResponse.RestaurantInfo(29L, "Curry House"),
                List.of(new CartItemResponse(31L, "Paneer", new BigDecimal("12.50"), 2,
                        new BigDecimal("25.00"), false, "OUT_OF_STOCK")), 2, new BigDecimal("25.00"));
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
