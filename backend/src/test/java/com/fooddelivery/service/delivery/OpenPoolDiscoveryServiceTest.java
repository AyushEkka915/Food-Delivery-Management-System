package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.OpenPoolDiscoveryResponse;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OpenPoolCandidate;
import com.fooddelivery.repository.OpenPoolCandidateCursor;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OpenPoolDiscoveryServiceTest {
    private static final long USER_ID = 71L;
    private static final Instant NOW = Instant.parse("2026-11-03T10:00:00Z");
    private static final LocalDateTime NOW_LOCAL = LocalDateTime.of(2026, 11, 3, 15, 30);

    @Mock private UserRepository userRepository;
    @Mock private DeliveryPartnerRepository partnerRepository;
    @Mock private DeliveryAssignmentRepository assignmentRepository;
    @Mock private DeliveryOrderPoolRepository poolRepository;
    @Mock private OpenPoolDiscoveryCursorCodec cursorCodec;
    private GeographicDistanceCalculator distanceCalculator;
    private OpenPoolDiscoveryService service;
    private User user;
    private DeliveryPartner partner;
    private AuthenticatedUser principal;

    @BeforeEach
    void setUp() {
        distanceCalculator = new GeographicDistanceCalculator();
        DeliveryAssignmentProperties assignmentProperties = new DeliveryAssignmentProperties();
        DeliveryPartnerProperties partnerProperties = new DeliveryPartnerProperties();
        service = new OpenPoolDiscoveryService(userRepository, partnerRepository, assignmentRepository,
                poolRepository, distanceCalculator, cursorCodec, assignmentProperties, partnerProperties,
                Clock.fixed(NOW, ZoneId.of("UTC")));
        user = user(USER_ID, "DELIVERY_PARTNER", UserStatus.ACTIVE);
        principal = principal(USER_ID);
        partner = approvedPartner(12.971600, 77.594600, NOW_LOCAL.minusSeconds(300));
        when(userRepository.findByIdWithRoles(USER_ID)).thenReturn(Optional.of(user));
        when(partnerRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(partner));
        lenient().when(assignmentRepository.existsActiveAssignmentForPartnerUserId(USER_ID)).thenReturn(false);
        lenient().when(poolRepository.findMaximumPoolId()).thenReturn(500L);
    }

    @Test
    void filtersByExactSnapshottedRadiusAndAdvancesFromLastRawCandidate() {
        OpenPoolCandidate outside = candidate(10L, 12.971600, 77.640000, "3.00");
        OpenPoolCandidate boundary = candidate(11L, 12.971600, 77.622252, "3.00");
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(1)))
                .thenReturn(List.of(outside), List.of(boundary));
        when(cursorCodec.encode(any(), eq(1), eq(1), eq(USER_ID))).thenReturn("next-token");

        OpenPoolDiscoveryResponse response = service.discover(0, 1, null, principal);

        assertEquals(List.of(11L), response.content().stream().map(value -> value.poolEntryId()).toList());
        assertEquals(true, response.hasNext());
        assertEquals("next-token", response.continuationToken());
        ArgumentCaptor<OpenPoolCandidateCursor> cursorCaptor = ArgumentCaptor.forClass(OpenPoolCandidateCursor.class);
        verify(poolRepository, org.mockito.Mockito.times(2))
                .findNearbyOpenCandidates(any(), eq(NOW_LOCAL), cursorCaptor.capture(), eq(1));
        assertEquals(null, cursorCaptor.getAllValues().getFirst().afterPoolId());
        assertEquals(10L, cursorCaptor.getAllValues().get(1).afterPoolId());
    }

    @Test
    void doesNotSkipRawCandidatesAfterFillingTheResponse() {
        OpenPoolCandidate first = candidate(10L, 12.971600, 77.600000, "15.00");
        OpenPoolCandidate second = candidate(11L, 12.971600, 77.601000, "15.00");
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(1)))
                .thenReturn(List.of(first, second));
        when(cursorCodec.encode(any(), eq(1), eq(1), eq(USER_ID))).thenReturn("next-token");

        service.discover(0, 1, null, principal);

        ArgumentCaptor<OpenPoolCandidateCursor> cursorCaptor = ArgumentCaptor.forClass(OpenPoolCandidateCursor.class);
        verify(cursorCodec).encode(cursorCaptor.capture(), eq(1), eq(1), eq(USER_ID));
        assertEquals(10L, cursorCaptor.getValue().afterPoolId());
    }

    @Test
    void capturesFreshHighWaterForPageZeroAndRequiresSignedCursorAfterward() {
        when(poolRepository.findMaximumPoolId()).thenReturn(601L);
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(20))).thenReturn(List.of());

        OpenPoolDiscoveryResponse first = service.discover(0, 20, null, principal);
        assertEquals(0, first.page());
        verify(poolRepository).findMaximumPoolId();

        ApiException missing = assertThrows(ApiException.class, () -> service.discover(1, 20, null, principal));
        assertEquals("INVALID_DISCOVERY_CURSOR", missing.getCode());
        ApiException suppliedOnRestart = assertThrows(ApiException.class,
                () -> service.discover(0, 20, "old-token", principal));
        assertEquals("INVALID_DISCOVERY_CURSOR", suppliedOnRestart.getCode());
    }

    @Test
    void continuationMustMatchPageSizeAndAuthenticatedPrincipal() {
        String token = "valid-token";
        OpenPoolDiscoveryCursorCodec.DecodedCursor bound = new OpenPoolDiscoveryCursorCodec.DecodedCursor(
                OpenPoolCandidateCursor.after(candidate(10L, 12.971600, 77.600000, "15.00"), 500L),
                1, 20, USER_ID);
        when(cursorCodec.decode(token)).thenReturn(bound);

        ApiException sizeMismatch = assertThrows(ApiException.class,
                () -> service.discover(1, 10, token, principal));
        assertEquals("INVALID_DISCOVERY_CURSOR", sizeMismatch.getCode());
        AuthenticatedUser otherPrincipal = principal(USER_ID + 1);
        when(userRepository.findByIdWithRoles(USER_ID + 1)).thenReturn(Optional.of(user));
        when(partnerRepository.findByUser_Id(USER_ID + 1)).thenReturn(Optional.of(partner));
        ApiException userMismatch = assertThrows(ApiException.class,
                () -> service.discover(1, 20, token, otherPrincipal));
        assertEquals("INVALID_DISCOVERY_CURSOR", userMismatch.getCode());
        verify(poolRepository, never()).findNearbyOpenCandidates(any(), any(), any(), any());
    }

    @Test
    void hasNextIsFalseWhenAShortRawPageIsExhausted() {
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(20)))
                .thenReturn(List.of(candidate(10L, 12.971600, 77.600000, "15.00")));

        OpenPoolDiscoveryResponse response = service.discover(0, 20, null, principal);

        assertEquals(false, response.hasNext());
        assertEquals(null, response.continuationToken());
        verify(cursorCodec, never()).encode(any(), anyInt(), anyInt(), anyLong());
        verify(poolRepository, never()).save(any());
        verify(poolRepository, never()).flush();
    }

    @Test
    void rejectsIneligiblePartnerStatesAndDoesNotQueryCandidates() {
        ReflectionTestUtils.setField(partner, "available", false);
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.discover(0, 20, null, principal));

        ReflectionTestUtils.setField(partner, "available", true);
        ReflectionTestUtils.setField(partner, "locationUpdatedAt", NOW_LOCAL.minusSeconds(301));
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.discover(0, 20, null, principal));

        ReflectionTestUtils.setField(partner, "locationUpdatedAt", NOW_LOCAL.plusSeconds(1));
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.discover(0, 20, null, principal));
        verify(poolRepository, never()).findNearbyOpenCandidates(any(), any(), any(), any());
    }

    @Test
    void activeAssignmentAndInvalidPaginationAreRejectedWithoutMutation() {
        when(assignmentRepository.existsActiveAssignmentForPartnerUserId(USER_ID)).thenReturn(true);
        assertCode("DELIVERY_PARTNER_BUSY", () -> service.discover(0, 20, null, principal));
        assertCode("INVALID_PAGINATION", () -> service.discover(-1, 20, null, principal));
        assertCode("INVALID_PAGINATION", () -> service.discover(0, 51, null, principal));
        verify(poolRepository, never()).save(any());
        verify(poolRepository, never()).flush();
    }

    @Test
    void requiresAnActiveDeliveryPartnerAccountAndAValidLocation() {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDED);
        assertCode("ACCOUNT_INACTIVE", () -> service.discover(0, 20, null, principal));

        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        Role customer = org.mockito.Mockito.mock(Role.class);
        when(customer.getName()).thenReturn("CUSTOMER");
        when(user.getRoles()).thenReturn(Set.of(customer));
        assertCode("DELIVERY_PARTNER_ROLE_REQUIRED", () -> service.discover(0, 20, null, principal));

        Role deliveryPartner = org.mockito.Mockito.mock(Role.class);
        when(deliveryPartner.getName()).thenReturn("DELIVERY_PARTNER");
        when(user.getRoles()).thenReturn(Set.of(deliveryPartner));
        when(partnerRepository.findByUser_Id(USER_ID)).thenReturn(Optional.empty());
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.discover(0, 20, null, principal));

        when(partnerRepository.findByUser_Id(USER_ID)).thenReturn(Optional.of(partner));
        ReflectionTestUtils.setField(partner, "currentLocation", null);
        assertCode("DELIVERY_PARTNER_NOT_ELIGIBLE", () -> service.discover(0, 20, null, principal));
    }

    @Test
    void exactRadiusBoundaryIsInclusiveAndRawScanningIsBounded() {
        OpenPoolCandidate atPartnerLocation = candidate(10L, 12.971600, 77.594600, "1.00");
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(1)))
                .thenReturn(List.of(atPartnerLocation));
        when(cursorCodec.encode(any(), eq(1), eq(1), eq(USER_ID))).thenReturn("more");

        OpenPoolDiscoveryResponse boundaryResponse = service.discover(0, 1, null, principal);
        assertEquals(1, boundaryResponse.content().size());
        assertEquals(new BigDecimal("0.000"), boundaryResponse.content().getFirst().distanceKm());

        OpenPoolCandidate outside = candidate(20L, 12.971600, 77.900000, "1.00");
        when(poolRepository.findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(1)))
                .thenReturn(List.of(outside), List.of(outside), List.of(outside), List.of(outside), List.of(outside));
        when(poolRepository.findMaximumPoolId()).thenReturn(600L);
        OpenPoolDiscoveryResponse bounded = service.discover(0, 1, null, principal);
        assertEquals(0, bounded.content().size());
        assertEquals(true, bounded.hasNext());
        verify(poolRepository, org.mockito.Mockito.times(6))
                .findNearbyOpenCandidates(any(), eq(NOW_LOCAL), any(), eq(1));
    }

    private static OpenPoolCandidate candidate(long poolId, double latitude, double longitude, String radiusKm) {
        LocalDateTime releasedAt = NOW_LOCAL.minusMinutes(5).plusSeconds(poolId);
        return new OpenPoolCandidate(poolId, poolId + 1000, releasedAt, NOW_LOCAL.plusMinutes(25),
                new BigDecimal(radiusKm), BigDecimal.valueOf(latitude), BigDecimal.valueOf(longitude));
    }

    private static DeliveryPartner approvedPartner(double latitude, double longitude, LocalDateTime updatedAt) {
        User owner = org.mockito.Mockito.mock(User.class);
        DeliveryPartner value = DeliveryPartner.create(owner, "BIKE", "DISCOVERY-71");
        Location location = org.mockito.Mockito.mock(Location.class);
        lenient().when(location.getLatitude()).thenReturn(BigDecimal.valueOf(latitude));
        lenient().when(location.getLongitude()).thenReturn(BigDecimal.valueOf(longitude));
        ReflectionTestUtils.setField(value, "id", 72L);
        ReflectionTestUtils.setField(value, "status", "APPROVED");
        ReflectionTestUtils.setField(value, "available", true);
        ReflectionTestUtils.setField(value, "currentLocation", location);
        ReflectionTestUtils.setField(value, "locationUpdatedAt", updatedAt);
        return value;
    }

    private static User user(long id, String roleName, UserStatus status) {
        Role role = org.mockito.Mockito.mock(Role.class);
        lenient().when(role.getName()).thenReturn(roleName);
        User value = org.mockito.Mockito.mock(User.class);
        when(value.getStatus()).thenReturn(status);
        when(value.getRoles()).thenReturn(Set.of(role));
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
