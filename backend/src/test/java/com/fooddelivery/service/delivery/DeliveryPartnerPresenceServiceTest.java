package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.DeliveryPartnerAvailabilityRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerLocationRequest;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.DeliveryPartnerStatus;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.LocationRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DeliveryPartnerPresenceServiceTest {
    private DeliveryPartnerRepository partners;
    private LocationRepository locations;
    private DeliveryPartnerPresenceService service;
    private DeliveryPartner partner;
    private AuthenticatedUser principal;

    @BeforeEach
    void setUp() {
        partners = mock(DeliveryPartnerRepository.class);
        locations = mock(LocationRepository.class);
        DeliveryPartnerProperties properties = new DeliveryPartnerProperties();
        service = new DeliveryPartnerPresenceService(partners, locations, properties,
                Clock.fixed(Instant.parse("2026-03-02T10:00:00Z"), ZoneOffset.UTC));
        User user = mock(User.class);
        when(user.getId()).thenReturn(45L);
        when(user.getEmail()).thenReturn("partner@example.test");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getStatus()).thenReturn(UserStatus.ACTIVE);
        when(user.getRoles()).thenReturn(Set.of());
        principal = AuthenticatedUser.from(user);
        partner = DeliveryPartner.create(user, "BIKE", "MP17AB1234");
    }

    @Test
    void approvedPartnerCanUpdateLocationThenGoOnline() {
        partner.transitionStatusTo(DeliveryPartnerStatus.APPROVED);
        when(partners.findByUserIdForUpdate(45L)).thenReturn(Optional.of(partner));
        when(locations.findByName("mealista-delivery-partner-45-current")).thenReturn(Optional.empty());
        when(locations.save(any(Location.class))).thenAnswer(call -> call.getArgument(0));
        var coordinateRequest = new DeliveryPartnerLocationRequest(new BigDecimal("27.180000"),
                new BigDecimal("78.010000"));

        var located = service.updateLocation(coordinateRequest, principal);
        var online = service.updateAvailability(new DeliveryPartnerAvailabilityRequest(true), principal);

        assertEquals(true, located.locationFresh());
        assertEquals(new BigDecimal("27.180000"), online.latitude());
        assertEquals(true, online.available());
        org.mockito.Mockito.verify(partners, org.mockito.Mockito.times(2)).save(partner);
    }

    @Test
    void pendingPartnerCannotGoOnline() {
        when(partners.findByUserIdForUpdate(45L)).thenReturn(Optional.of(partner));
        ApiException error = assertThrows(ApiException.class, () -> service.updateAvailability(
                new DeliveryPartnerAvailabilityRequest(true), principal));
        assertEquals("DELIVERY_PARTNER_NOT_APPROVED", error.getCode());
    }

    @Test
    void invalidCoordinatesAreRejectedByLocationDomainObject() {
        assertThrows(IllegalArgumentException.class, () -> Location.deliveryPartnerCurrent("test",
                new BigDecimal("91"), new BigDecimal("10")));
    }
}
