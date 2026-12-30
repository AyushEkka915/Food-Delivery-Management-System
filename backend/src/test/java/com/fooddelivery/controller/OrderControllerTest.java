package com.fooddelivery.controller;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fooddelivery.config.CsrfConfiguration;
import com.fooddelivery.config.RefreshCookieProperties;
import com.fooddelivery.config.SecurityConfig;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.order.OrderItemResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.AuthenticatedUser;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.service.OrderService;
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
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
@Import({SecurityConfig.class, CsrfConfiguration.class, JwtAuthenticationFilter.class,
        ApiAuthenticationEntryPoint.class, OrderControllerTest.CookieTestConfiguration.class})
class OrderControllerTest {
    @Autowired private MockMvc mockMvc;
    @MockitoBean private OrderService orderService;
    @MockitoBean private JwtService jwtService;
    @MockitoBean private UserDetailsService userDetailsService;

    @Test
    void customerCanReadPagedHistoryInStandardEnvelope() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");
        when(orderService.listMyOrders(0, 10, principal)).thenReturn(page(List.of(orderResponse())));

        mockMvc.perform(get("/api/v1/orders").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].id").value(501))
                .andExpect(jsonPath("$.data.content[0].items[0].name").value("Paneer"));

        verify(orderService).listMyOrders(0, 10, principal);
    }

    @Test
    void historyPassesExplicitPaginationToService() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");
        PageResponse<OrderResponse> pageTwo = new PageResponse<>(List.of(orderResponse()), 2, 25, 51, 3,
                false, true, false, true);
        when(orderService.listMyOrders(2, 25, principal)).thenReturn(pageTwo);

        mockMvc.perform(get("/api/v1/orders").param("page", "2").param("size", "25")
                        .with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(25))
                .andExpect(jsonPath("$.data.totalElements").value(51))
                .andExpect(jsonPath("$.data.totalPages").value(3))
                .andExpect(jsonPath("$.data.content[0].id").value(501));

        verify(orderService).listMyOrders(2, 25, principal);
    }

    @Test
    void detailReturnsSavedOrderSnapshot() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");
        when(orderService.getMyOrder(501L, principal)).thenReturn(orderResponse());

        mockMvc.perform(get("/api/v1/orders/501").with(user(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.addressSnapshot.line1").value("1 Test Avenue"))
                .andExpect(jsonPath("$.data.items[0].unitPrice").value(12.50))
                .andExpect(jsonPath("$.data.paymentStatus").value("PENDING"));

        verify(orderService).getMyOrder(501L, principal);
    }

    @Test
    void malformedPaginationAndOrderIdsReturnStandardBadRequestErrors() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");

        mockMvc.perform(get("/api/v1/orders").param("page", "not-a-number").with(user(principal)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PAGINATION"));
        mockMvc.perform(get("/api/v1/orders/0").with(user(principal)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ORDER_ID"));
        mockMvc.perform(get("/api/v1/orders/nope").with(user(principal)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ORDER_ID"));

        verify(orderService, never()).listMyOrders(org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any());
        verify(orderService, never()).getMyOrder(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void serviceNotFoundErrorUsesStandardApiErrorFormat() throws Exception {
        AuthenticatedUser principal = principal(42L, "CUSTOMER");
        when(orderService.getMyOrder(999L, principal))
                .thenThrow(new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order was not found"));

        mockMvc.perform(get("/api/v1/orders/999").with(user(principal)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Order was not found"));
    }

    @Test
    void unauthenticatedAndNonCustomerRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/orders/501").with(user(principal(77L, "RESTAURANT"))))
                .andExpect(status().isForbidden());
    }

    private static PageResponse<OrderResponse> page(List<OrderResponse> content) {
        return new PageResponse<>(content, 0, 10, content.size(), content.isEmpty() ? 0 : 1,
                true, true, false, false);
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

    private static AuthenticatedUser principal(Long userId, String roleName) {
        com.fooddelivery.entity.Role role = org.mockito.Mockito.mock(com.fooddelivery.entity.Role.class);
        when(role.getName()).thenReturn(roleName);
        com.fooddelivery.entity.User user = org.mockito.Mockito.mock(com.fooddelivery.entity.User.class);
        when(user.getId()).thenReturn(userId);
        when(user.getEmail()).thenReturn("orders@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

    @TestConfiguration
    static class CookieTestConfiguration {
        @Bean
        RefreshCookieProperties testRefreshCookieProperties() {
            return new RefreshCookieProperties("refresh_token", true, true, "Strict", "/api/v1/auth");
        }
    }
}
