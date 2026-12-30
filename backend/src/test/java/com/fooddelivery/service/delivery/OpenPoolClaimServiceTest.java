package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.OpenPoolClaimResponse;
import com.fooddelivery.entity.DeliveryAssignment;
import com.fooddelivery.entity.DeliveryAssignmentSource;
import com.fooddelivery.entity.DeliveryAssignmentStatus;
import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.entity.DeliveryOrderPoolStatus;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Order;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OrderRepository;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.InOrder;
import org.mockito.quality.Strictness;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OpenPoolClaimServiceTest {
    private static final long USER_ID = 71L;
    private static final long PARTNER_ID = 72L;
    private static final long ORDER_ID = 800L;
    private static final long POOL_ID = 900L;
    private static final Instant NOW = Instant.parse("2026-11-03T10:00:00Z");
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW_LOCAL = LocalDateTime.of(2026, 11, 3, 15, 30);

    @Mock private UserRepository userRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryOrderPoolRepository poolRepository;
    @Mock private User user;
    @Mock private Order order;
    @Mock private DeliveryPartner partner;
    @Mock private Location location;
    private OpenPoolClaimService service;
    private DeliveryOrderPool pool;
    private AuthenticatedUser principal;

    @BeforeEach
    void setUp() {
        Role role = org.mockito.Mockito.mock(Role.class);
        when(role.getName()).thenReturn("DELIVERY_PARTNER");
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(user.getId()).thenReturn(USER_ID);
        when(user.getRoles()).thenReturn(Set.of(role));
        when(userRepository.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(user));
        when(order.getId()).thenReturn(ORDER_ID);
        when(order.getStatus()).thenReturn("ASSIGNED");
        when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        when(partner.getId()).thenReturn(PARTNER_ID);
        when(partner.getUser()).thenReturn(user);
        when(partner.getStatus()).thenReturn("APPROVED");
        when(partner.isAvailable()).thenReturn(true);
        when(partner.getCurrentLocation()).thenReturn(location);
        when(partner.getLocationUpdatedAt()).thenReturn(NOW_LOCAL.minusSeconds(30));
        when(location.getLatitude()).thenReturn(new BigDecimal("12.971600"));
        when(location.getLongitude()).thenReturn(new BigDecimal("77.594600"));
        when(partnerRepository.findPartnerIdByUserId(USER_ID)).thenReturn(Optional.of(PARTNER_ID));
        when(partnerRepository.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(assignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.empty());
        when(assignmentRepository.findActiveByPartnerIdsForUpdate(anyCollection())).thenReturn(List.of());
        when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.empty());
        when(assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID)).thenReturn(List.of());
        when(poolRepository.findOrderIdById(POOL_ID)).thenReturn(Optional.of(ORDER_ID));
        pool = pool(NOW_LOCAL.minusMinutes(20), NOW_LOCAL.plusMinutes(10));
        when(poolRepository.findByIdForUpdate(POOL_ID)).thenReturn(Optional.of(pool));
        when(assignmentRepository.saveAndFlush(any(DeliveryAssignment.class))).thenAnswer(invocation -> {
            DeliveryAssignment assignment = invocation.getArgument(0);
            ReflectionTestUtils.setField(assignment, "id", 1001L);
            return assignment;
        });
        when(poolRepository.saveAndFlush(any(DeliveryOrderPool.class))).thenAnswer(invocation -> invocation.getArgument(0));
        service = new OpenPoolClaimService(userRepository, orderRepository, partnerRepository, assignmentRepository,
                poolRepository, new GeographicDistanceCalculator(), new DeliveryPartnerProperties(),
                Clock.fixed(NOW, ZoneId.of("UTC")));
        principal = principal(USER_ID);
    }

    @Test
    void claimsOpenPoolCreatesAcceptedAttemptAndPreservesAssignedOrderAndHistory() {
        DeliveryAssignment oldAttempt = org.mockito.Mockito.mock(DeliveryAssignment.class);
        when(oldAttempt.getAttemptNo()).thenReturn(4);
        when(assignmentRepository.findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID)).thenReturn(List.of(oldAttempt));

        OpenPoolClaimResponse response = service.claim(POOL_ID, principal);

        assertEquals(POOL_ID, response.poolEntryId());
        assertEquals(ORDER_ID, response.orderId());
        assertEquals(1001L, response.assignmentId());
        assertEquals(5, response.attemptNo());
        assertEquals("ACCEPTED", response.assignmentStatus());
        assertEquals(NOW_LOCAL, response.acceptedAt());
        assertEquals(DeliveryOrderPoolStatus.CLAIMED, pool.getStatus());
        assertEquals(NOW_LOCAL, pool.getClaimedAt());
        assertEquals(1001L, pool.getClaimedAssignment().getId());
        assertEquals("ASSIGNED", order.getStatus());
        verify(order, never()).assignDelivery(any());
        verify(assignmentRepository).findAllByOrder_IdOrderByAttemptNoAscIdAsc(ORDER_ID);
        verify(assignmentRepository, never()).delete(oldAttempt);
        InOrder lockOrder = org.mockito.Mockito.inOrder(userRepository, orderRepository,
                partnerRepository, assignmentRepository, poolRepository);
        lockOrder.verify(userRepository).findByIdForUpdate(USER_ID);
        lockOrder.verify(poolRepository).findOrderIdById(POOL_ID);
        lockOrder.verify(orderRepository).findByIdForUpdate(ORDER_ID);
        lockOrder.verify(partnerRepository).findPartnerIdByUserId(USER_ID);
        lockOrder.verify(assignmentRepository).findActiveLockTargetByOrderId(ORDER_ID);
        lockOrder.verify(partnerRepository).findByIdForUpdate(PARTNER_ID);
        lockOrder.verify(assignmentRepository).findActiveByPartnerIdsForUpdate(anyCollection());
        lockOrder.verify(poolRepository).findByIdForUpdate(POOL_ID);
    }

    @Test
    void rejectsInactiveAccountOrMissingDeliveryPartnerRole() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE", () -> service.claim(POOL_ID, principal));

        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.claim(POOL_ID, principal));
        verify(poolRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void rejectsUnapprovedPartner() {
        when(partner.getStatus()).thenReturn("PENDING");
        assertCode("DELIVERY_PARTNER_NOT_APPROVED", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
    }

    @Test
    void rejectsStaleAndFuturePartnerLocations() {
        when(partner.getLocationUpdatedAt()).thenReturn(NOW_LOCAL.minusSeconds(301));
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.claim(POOL_ID, principal));
        when(partner.getLocationUpdatedAt()).thenReturn(NOW_LOCAL.plusSeconds(1));
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
    }

    @Test
    void rejectsPartnerOutsideSnapshottedRadius() {
        when(location.getLatitude()).thenReturn(new BigDecimal("13.100000"));
        assertCode("DELIVERY_PARTNER_OUTSIDE_POOL_RADIUS", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
    }

    @Test
    void rejectsPartnerWithAnotherActiveAssignment() {
        DeliveryAssignment active = org.mockito.Mockito.mock(DeliveryAssignment.class);
        Order otherOrder = otherOrder(801L);
        when(active.getOrder()).thenReturn(otherOrder);
        when(active.getPartner()).thenReturn(partner);
        when(assignmentRepository.findActiveByPartnerIdsForUpdate(anyCollection())).thenReturn(List.of(active));

        assertCode("DELIVERY_PARTNER_BUSY", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
    }

    @Test
    void rejectsOrderThatAlreadyHasAnActiveAssignment() {
        DeliveryAssignmentRepository.ActiveAssignmentLockTarget target =
                org.mockito.Mockito.mock(DeliveryAssignmentRepository.ActiveAssignmentLockTarget.class);
        when(target.getPartnerId()).thenReturn(PARTNER_ID);
        when(assignmentRepository.findActiveLockTargetByOrderId(ORDER_ID)).thenReturn(Optional.of(target));
        DeliveryAssignment active = org.mockito.Mockito.mock(DeliveryAssignment.class);
        when(active.getOrder()).thenReturn(order);
        when(active.getPartner()).thenReturn(partner);
        when(assignmentRepository.findActiveByPartnerIdsForUpdate(anyCollection())).thenReturn(List.of(active));
        when(assignmentRepository.findActiveByOrderIdForUpdate(ORDER_ID)).thenReturn(Optional.of(active));

        assertCode("OPEN_POOL_ORDER_ALREADY_ASSIGNED", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
        verify(assignmentRepository, never()).saveAndFlush(any(DeliveryAssignment.class));
    }

    @Test
    void rejectsAlreadyClaimedAndExpiredPoolEntries() {
        DeliveryOrderPool claimed = org.mockito.Mockito.mock(DeliveryOrderPool.class);
        when(claimed.getOrder()).thenReturn(order);
        when(claimed.getStatus()).thenReturn(DeliveryOrderPoolStatus.CLAIMED);
        when(poolRepository.findByIdForUpdate(POOL_ID)).thenReturn(Optional.of(claimed));
        assertCode("OPEN_POOL_ENTRY_ALREADY_CLAIMED", () -> service.claim(POOL_ID, principal));

        when(poolRepository.findByIdForUpdate(POOL_ID)).thenReturn(Optional.of(
                pool(NOW_LOCAL.minusMinutes(30), NOW_LOCAL)));
        assertCode("OPEN_POOL_ENTRY_EXPIRED", () -> service.claim(POOL_ID, principal));
    }

    @Test
    void rejectsOrderThatIsNoLongerAssigned() {
        when(order.getStatus()).thenReturn("CANCELLED");
        assertCode("ORDER_NOT_DISPATCHABLE", () -> service.claim(POOL_ID, principal));
        verify(poolRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void translatesAssignmentUniquenessFailureAndDoesNotClaimPool() {
        when(assignmentRepository.saveAndFlush(any(DeliveryAssignment.class)))
                .thenThrow(new DataIntegrityViolationException("constraint details are intentionally not surfaced"));

        assertCode("OPEN_POOL_CLAIM_CONFLICT", () -> service.claim(POOL_ID, principal));
        assertEquals(DeliveryOrderPoolStatus.OPEN, pool.getStatus());
        verify(poolRepository, never()).saveAndFlush(any(DeliveryOrderPool.class));
    }

    @Test
    void poolClaimFailurePropagatesAfterAssignmentPersistenceAttempt() {
        DeliveryOrderPool failingPool = org.mockito.Mockito.mock(DeliveryOrderPool.class);
        when(failingPool.getOrder()).thenReturn(order);
        when(failingPool.getStatus()).thenReturn(DeliveryOrderPoolStatus.OPEN);
        when(failingPool.getExpiresAt()).thenReturn(NOW_LOCAL.plusMinutes(10));
        when(failingPool.getRestaurantLatitude()).thenReturn(new BigDecimal("12.971600"));
        when(failingPool.getRestaurantLongitude()).thenReturn(new BigDecimal("77.594600"));
        when(failingPool.getRadiusKm()).thenReturn(new BigDecimal("3.00"));
        doThrow(new IllegalStateException("domain transition failed"))
                .when(failingPool).claim(any(DeliveryAssignment.class), any(LocalDateTime.class));
        when(poolRepository.findByIdForUpdate(POOL_ID)).thenReturn(Optional.of(failingPool));

        assertThrows(IllegalStateException.class, () -> service.claim(POOL_ID, principal));
        verify(assignmentRepository).saveAndFlush(any(DeliveryAssignment.class));
        verify(poolRepository, never()).saveAndFlush(any(DeliveryOrderPool.class));
    }

    @Test
    void requestIdentityIsTakenOnlyFromPrincipalAndAttemptIsOpenPoolAccepted() {
        service.claim(POOL_ID, principal);
        verify(userRepository).findByIdForUpdate(USER_ID);
        verify(partnerRepository).findPartnerIdByUserId(USER_ID);
        verify(assignmentRepository).saveAndFlush(org.mockito.ArgumentMatchers.argThat(assignment ->
                assignment.getAssignmentSource() == DeliveryAssignmentSource.OPEN_POOL
                        && DeliveryAssignmentStatus.ACCEPTED.name().equals(assignment.getStatus())
                        && assignment.getOrder() == order && assignment.getPartner() == partner));
    }

    private DeliveryOrderPool pool(LocalDateTime releasedAt, LocalDateTime expiresAt) {
        DeliveryOrderPool value = DeliveryOrderPool.release(order, 1, releasedAt, expiresAt,
                new BigDecimal("3.00"), new BigDecimal("12.971600"), new BigDecimal("77.594600"));
        ReflectionTestUtils.setField(value, "id", POOL_ID);
        return value;
    }

    private static Order otherOrder(long id) {
        Order value = org.mockito.Mockito.mock(Order.class);
        when(value.getId()).thenReturn(id);
        return value;
    }

    private static AuthenticatedUser principal(long userId) {
        AuthenticatedUser value = org.mockito.Mockito.mock(AuthenticatedUser.class);
        when(value.getUserId()).thenReturn(userId);
        return value;
    }

    private static void assertCode(String code, Runnable action) {
        ApiException exception = assertThrows(ApiException.class, action::run);
        assertEquals(code, exception.getCode());
    }
}
