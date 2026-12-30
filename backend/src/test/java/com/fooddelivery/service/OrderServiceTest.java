package com.fooddelivery.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.OrderItem;
import com.fooddelivery.entity.Payment;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.OrderItemRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.PaymentRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {
    private static final Long CUSTOMER_ID = 42L;

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private UserRepository userRepository;

    private OrderService orderService;
    private AuthenticatedUser customerPrincipal;
    private User currentCustomer;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(orderRepository, orderItemRepository, paymentRepository, userRepository);
        Role customerRole = org.mockito.Mockito.mock(Role.class);
        when(customerRole.getName()).thenReturn("CUSTOMER");
        currentCustomer = org.mockito.Mockito.mock(User.class);
        when(currentCustomer.getId()).thenReturn(CUSTOMER_ID);
        when(currentCustomer.getEmail()).thenReturn("orders@example.com");
        when(currentCustomer.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(currentCustomer.getRoles()).thenReturn(Set.of(customerRole));
        lenient().when(currentCustomer.getStatus()).thenReturn(UserStatus.ACTIVE);
        customerPrincipal = AuthenticatedUser.from(currentCustomer);
    }

    @Test
    void historyUsesAuthenticatedCustomerAndRequestedPageWithStableNewestFirstSort() {
        Order newest = order(102L, "Newer item snapshot", "13.00");
        Order older = order(101L, "Older item snapshot", "8.00");
        PageRequest pageable = PageRequest.of(2, 7,
                Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id")));
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findAllByCustomer_Id(CUSTOMER_ID, pageable))
                .thenReturn(new PageImpl<>(List.of(newest, older), pageable, 23));
        when(orderItemRepository.findAllByOrderIdsOrderByOrderIdAscIdAsc(List.of(102L, 101L)))
                .thenReturn(List.of(item(newest, "Newer item snapshot", "13.00"),
                        item(older, "Older item snapshot", "8.00")));
        when(paymentRepository.findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(List.of(102L, 101L)))
                .thenReturn(List.of(payment(newest, "COD", "COD"), payment(older, "COD", "COD")));

        PageResponse<OrderResponse> result = orderService.listMyOrders(2, 7, customerPrincipal);

        assertEquals(2, result.page());
        assertEquals(7, result.size());
        assertEquals(23, result.totalElements());
        assertEquals(List.of(102L, 101L), result.content().stream().map(OrderResponse::id).toList());
        assertEquals("Newer item snapshot", result.content().getFirst().items().getFirst().name());
        assertEquals("Older item snapshot", result.content().get(1).items().getFirst().name());
        verify(orderRepository).findAllByCustomer_Id(CUSTOMER_ID, pageable);
        verify(orderItemRepository).findAllByOrderIdsOrderByOrderIdAscIdAsc(List.of(102L, 101L));
        verify(paymentRepository).findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(List.of(102L, 101L));
        verify(orderItemRepository, never()).findAllByOrderIdOrderByIdAsc(org.mockito.ArgumentMatchers.any());
        verify(paymentRepository, never()).findAllByOrder_IdOrderByCreatedAtAscIdAsc(
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void historyDefaultsAreSuppliedByTheControllerAndServiceUsesStableIdTieBreaker() {
        PageRequest expected = PageRequest.of(0, 10,
                Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id")));
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findAllByCustomer_Id(CUSTOMER_ID, expected))
                .thenReturn(new PageImpl<>(List.of(), expected, 0));

        orderService.listMyOrders(0, 10, customerPrincipal);

        verify(orderRepository).findAllByCustomer_Id(CUSTOMER_ID, expected);
        verify(orderItemRepository, never()).findAllByOrderIdsOrderByOrderIdAscIdAsc(
                org.mockito.ArgumentMatchers.anyCollection());
        verify(paymentRepository, never()).findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(
                org.mockito.ArgumentMatchers.anyCollection());
    }

    @Test
    void rejectsNegativePageBeforeRepositoryAccess() {
        assertApiError("INVALID_PAGINATION", HttpStatus.BAD_REQUEST,
                () -> orderService.listMyOrders(-1, 10, customerPrincipal));
        verifyNoInteractions(userRepository, orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void rejectsSizeBelowOneBeforeRepositoryAccess() {
        assertApiError("INVALID_PAGINATION", HttpStatus.BAD_REQUEST,
                () -> orderService.listMyOrders(0, 0, customerPrincipal));
        verifyNoInteractions(userRepository, orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void rejectsSizeAboveFiftyBeforeRepositoryAccess() {
        assertApiError("INVALID_PAGINATION", HttpStatus.BAD_REQUEST,
                () -> orderService.listMyOrders(0, 51, customerPrincipal));
        verifyNoInteractions(userRepository, orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void acceptsMaximumPageSizeOfFifty() {
        PageRequest expected = PageRequest.of(0, 50,
                Sort.by(Sort.Order.desc("placedAt"), Sort.Order.desc("id")));
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findAllByCustomer_Id(CUSTOMER_ID, expected))
                .thenReturn(new PageImpl<>(List.of(), expected, 0));

        assertEquals(50, orderService.listMyOrders(0, 50, customerPrincipal).size());
        verify(orderRepository).findAllByCustomer_Id(CUSTOMER_ID, expected);
    }

    @Test
    void historySelectsCodByBothProviderAndMethod() {
        Order order = order(103L, "Saved name", "11.25");
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findAllByCustomer_Id(org.mockito.ArgumentMatchers.eq(CUSTOMER_ID),
                org.mockito.ArgumentMatchers.any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(order)));
        when(orderItemRepository.findAllByOrderIdsOrderByOrderIdAscIdAsc(List.of(103L)))
                .thenReturn(List.of(item(order, "Saved name", "11.25")));
        when(paymentRepository.findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(List.of(103L)))
                .thenReturn(List.of(payment(order, "ONLINE", "COD"), payment(order, "COD", "ONLINE"),
                        payment(order, "COD", "COD")));

        OrderResponse response = orderService.listMyOrders(0, 10, customerPrincipal).content().getFirst();

        assertEquals("PENDING", response.paymentStatus());
    }

    @Test
    void missingCodPaymentIsReportedAsInconsistentOrderData() {
        assertPaymentInvariant(List.of());
    }

    @Test
    void duplicateCodPaymentsAreReportedAsInconsistentOrderData() {
        Order order = order(104L, "Saved", "9.00");
        assertPaymentInvariant(List.of(payment(order, "COD", "COD"), payment(order, "COD", "COD")));
    }

    @Test
    void detailUsesCustomerScopedLookupAndMapsSavedSnapshots() {
        Order order = order(201L, "Historic menu name", "7.35");
        OrderItem item = item(order, "Historic menu name", "7.35");
        Payment payment = payment(order, "COD", "COD");
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findByIdAndCustomerId(201L, CUSTOMER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findAllByOrderIdOrderByIdAsc(201L)).thenReturn(List.of(item));
        when(paymentRepository.findAllByOrder_IdOrderByCreatedAtAscIdAsc(201L)).thenReturn(List.of(payment));

        OrderResponse response = orderService.getMyOrder(201L, customerPrincipal);

        assertEquals("historic line 1", response.addressSnapshot().line1());
        assertEquals("Historic menu name", response.items().getFirst().name());
        assertEquals(new BigDecimal("7.35"), response.items().getFirst().unitPrice());
        assertEquals("PENDING", response.paymentStatus());
        verify(orderRepository).findByIdAndCustomerId(201L, CUSTOMER_ID);
        verify(orderRepository, never()).findById(201L);
    }

    @Test
    void nonexistentOrderReturnsOrderNotFound() {
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findByIdAndCustomerId(202L, CUSTOMER_ID)).thenReturn(Optional.empty());

        assertApiError("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> orderService.getMyOrder(202L, customerPrincipal));
    }

    @Test
    void foreignOwnedOrderUsesTheSameScopedNotFoundResponse() {
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findByIdAndCustomerId(203L, CUSTOMER_ID)).thenReturn(Optional.empty());

        ApiException error = assertThrows(ApiException.class,
                () -> orderService.getMyOrder(203L, customerPrincipal));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertEquals("ORDER_NOT_FOUND", error.getCode());
        verifyNoInteractions(orderItemRepository, paymentRepository);
    }

    @Test
    void rejectsNonpositiveOrderId() {
        assertApiError("INVALID_ORDER_ID", HttpStatus.BAD_REQUEST,
                () -> orderService.getMyOrder(0L, customerPrincipal));
        verifyNoInteractions(userRepository, orderRepository, orderItemRepository, paymentRepository);
    }

    @Test
    void rejectsInactiveCustomerAndNonCustomerPrincipal() {
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(currentCustomer.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertApiError("ACCOUNT_INACTIVE", HttpStatus.FORBIDDEN,
                () -> orderService.listMyOrders(0, 10, customerPrincipal));

        Role restaurantRole = org.mockito.Mockito.mock(Role.class);
        when(restaurantRole.getName()).thenReturn("RESTAURANT");
        User restaurantUser = org.mockito.Mockito.mock(User.class);
        when(restaurantUser.getId()).thenReturn(77L);
        when(restaurantUser.getEmail()).thenReturn("manager@example.com");
        when(restaurantUser.getPasswordHashForAuthentication()).thenReturn("internal-test-hash");
        when(restaurantUser.getRoles()).thenReturn(Set.of(restaurantRole));
        AuthenticatedUser manager = AuthenticatedUser.from(restaurantUser);
        assertApiError("CUSTOMER_ROLE_REQUIRED", HttpStatus.FORBIDDEN,
                () -> orderService.listMyOrders(0, 10, manager));
    }

    @Test
    void rejectsCustomerMissingFromCurrentDatabase() {
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.empty());

        assertApiError("CUSTOMER_NOT_FOUND", HttpStatus.NOT_FOUND,
                () -> orderService.listMyOrders(0, 10, customerPrincipal));
        verifyNoInteractions(orderRepository, orderItemRepository, paymentRepository);
    }

    private void assertPaymentInvariant(List<Payment> candidatePayments) {
        Order order = order(105L, "Saved", "9.00");
        when(userRepository.findById(CUSTOMER_ID)).thenReturn(Optional.of(currentCustomer));
        when(orderRepository.findAllByCustomer_Id(org.mockito.ArgumentMatchers.eq(CUSTOMER_ID),
                org.mockito.ArgumentMatchers.any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(order)));
        when(orderItemRepository.findAllByOrderIdsOrderByOrderIdAscIdAsc(List.of(105L)))
                .thenReturn(List.of(item(order, "Saved", "9.00")));
        when(paymentRepository.findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(List.of(105L)))
                .thenReturn(candidatePayments);

        ApiException error = assertThrows(ApiException.class,
                () -> orderService.listMyOrders(0, 10, customerPrincipal));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, error.getStatus());
        assertEquals("ORDER_PAYMENT_INCONSISTENT", error.getCode());
    }

    private static Order order(Long id, String ignoredCurrentMenuName, String ignoredCurrentPrice) {
        Order order = org.mockito.Mockito.mock(Order.class);
        lenient().when(order.getId()).thenReturn(id);
        lenient().when(order.getOrderNumber()).thenReturn("order-" + id);
        lenient().when(order.getStatus()).thenReturn("PLACED");
        lenient().when(order.getAddressSnapshot()).thenReturn(Map.of(
                "label", "Home", "line1", "historic line 1", "city", "Delhi", "pincode", "110001"));
        lenient().when(order.getSubtotal()).thenReturn(new BigDecimal("7.35"));
        lenient().when(order.getDeliveryFee()).thenReturn(new BigDecimal("0.00"));
        lenient().when(order.getTax()).thenReturn(new BigDecimal("0.00"));
        lenient().when(order.getDiscount()).thenReturn(new BigDecimal("0.00"));
        lenient().when(order.getTotal()).thenReturn(new BigDecimal("7.35"));
        lenient().when(order.getPaymentMethod()).thenReturn("COD");
        lenient().when(order.getPlacedAt()).thenReturn(
                LocalDateTime.parse("2026-06-10T17:30:00").minusMinutes(id % 100));
        return order;
    }

    private static OrderItem item(Order order, String snapshotName, String snapshotPrice) {
        BigDecimal price = new BigDecimal(snapshotPrice);
        return OrderItem.create(order, null, snapshotName, price, 1, price, null);
    }

    private static Payment payment(Order order, String provider, String method) {
        return Payment.create(order, provider, "order-test-payment-key", BigDecimal.ONE, method);
    }

    private static void assertApiError(String code, HttpStatus status, org.junit.jupiter.api.function.Executable action) {
        ApiException error = assertThrows(ApiException.class, action);
        assertEquals(status, error.getStatus());
        assertEquals(code, error.getCode());
    }
}
