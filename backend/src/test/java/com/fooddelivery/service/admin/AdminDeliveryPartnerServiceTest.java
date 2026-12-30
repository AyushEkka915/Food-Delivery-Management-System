package com.fooddelivery.service.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.DeliveryPartnerStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminDeliveryPartnerServiceTest {
    @Mock private DeliveryPartnerRepository partners;

    @Test
    void approvesPendingPartnerWithoutMakingPartnerAvailable() {
        User partnerUser = user(10L, "partner@example.com");
        DeliveryPartner partner = DeliveryPartner.create(partnerUser, "BIKE", "MP17AB1234");
        when(partners.findByIdForUpdate(30L)).thenReturn(Optional.of(partner));

        var response = new AdminDeliveryPartnerService(partners).updateStatus(30L,
                DeliveryPartnerStatus.APPROVED, admin(99L));

        assertEquals("APPROVED", partner.getStatus());
        assertEquals(false, partner.isAvailable());
        assertEquals("APPROVED", response.status());
        assertEquals(false, response.available());
    }

    @Test
    void rejectsPendingPartnerAndKeepsItUnavailable() {
        User partnerUser = user(10L, "partner@example.com");
        DeliveryPartner partner = DeliveryPartner.create(partnerUser, "BIKE", "MP17AB1234");
        when(partners.findByIdForUpdate(30L)).thenReturn(Optional.of(partner));

        var response = new AdminDeliveryPartnerService(partners).updateStatus(30L,
                DeliveryPartnerStatus.REJECTED, admin(99L));

        assertEquals("REJECTED", partner.getStatus());
        assertEquals(false, partner.isAvailable());
        assertEquals("REJECTED", response.status());
    }

    @Test
    void preventsRepeatDecisionAndAdministratorManagingOwnProfile() {
        User partnerUser = userWithId(10L);
        DeliveryPartner approved = DeliveryPartner.create(partnerUser, "BIKE", "MP17AB1234");
        approved.transitionStatusTo(DeliveryPartnerStatus.APPROVED);
        when(partners.findByIdForUpdate(30L)).thenReturn(Optional.of(approved));
        ApiException repeat = assertThrows(ApiException.class, () -> new AdminDeliveryPartnerService(partners)
                .updateStatus(30L, DeliveryPartnerStatus.REJECTED, admin(99L)));
        assertEquals("INVALID_DELIVERY_PARTNER_STATUS_TRANSITION", repeat.getCode());

        DeliveryPartner ownProfile = DeliveryPartner.create(userWithId(99L),
                "BIKE", "MP17AB1235");
        when(partners.findByIdForUpdate(31L)).thenReturn(Optional.of(ownProfile));
        ApiException own = assertThrows(ApiException.class, () -> new AdminDeliveryPartnerService(partners)
                .updateStatus(31L, DeliveryPartnerStatus.APPROVED, admin(99L)));
        assertEquals("CANNOT_MANAGE_OWN_DELIVERY_PARTNER_PROFILE", own.getCode());
    }

    private static AuthenticatedUser admin(Long id) {
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("ADMIN");
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getEmail()).thenReturn("admin@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(java.util.Set.of(role));
        return AuthenticatedUser.from(user);
    }
    private static User user(Long id, String email) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getName()).thenReturn("Test user");
        when(user.getEmail()).thenReturn(email);
        when(user.getPhone()).thenReturn("+919876543210");
        return user;
    }

    private static User userWithId(Long id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }
}
