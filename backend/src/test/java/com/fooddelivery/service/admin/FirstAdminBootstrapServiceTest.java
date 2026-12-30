package com.fooddelivery.service.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class FirstAdminBootstrapServiceTest {
    private static final String TEST_PASSWORD = "unit-test-password-42";

    @Mock private RoleRepository roles;
    @Mock private UserRepository users;
    private PasswordEncoder passwordEncoder;
    private FirstAdminBootstrapService service;
    private Role adminRole;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        service = new FirstAdminBootstrapService(roles, users, passwordEncoder);
        adminRole = org.mockito.Mockito.mock(Role.class);
        lenient().when(adminRole.getName()).thenReturn("ADMIN");
        lenient().when(roles.findByNameForUpdate("ADMIN")).thenReturn(Optional.of(adminRole));
        lenient().when(users.countUsersByRoleName("ADMIN")).thenReturn(0L);
        lenient().when(users.existsByEmailIgnoreCase("first.admin@example.test")).thenReturn(false);
        lenient().when(users.existsByPhone("+15555550123")).thenReturn(false);
        lenient().when(users.saveAndFlush(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsActiveAdminWithOnlyAdminRoleAndBCryptPasswordHash() {
        service.bootstrapFirstAdmin(" First Admin ", " FIRST.ADMIN@example.test ", " +15555550123 ", TEST_PASSWORD);

        ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(savedUser.capture());
        User user = savedUser.getValue();
        assertEquals("first.admin@example.test", user.getEmail());
        assertEquals(UserStatus.ACTIVE, user.getStatus());
        assertEquals(1, user.getRoles().size());
        assertEquals("ADMIN", user.getRoles().iterator().next().getName());
        assertFalse(user.getPasswordHashForAuthentication().equals(TEST_PASSWORD));
        assertTrue(passwordEncoder.matches(TEST_PASSWORD, user.getPasswordHashForAuthentication()));
    }

    @Test
    void refusesCreationWhenAnAdminAlreadyExists() {
        when(users.countUsersByRoleName("ADMIN")).thenReturn(1L);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.bootstrapFirstAdmin("First Admin", "first.admin@example.test", "+15555550123", TEST_PASSWORD));

        assertTrue(error.getMessage().contains("already exists"));
        verify(users, never()).saveAndFlush(any(User.class));
    }

    @Test
    void invalidBootstrapValuesFailBeforeAnyRepositoryAccess() {
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> service.bootstrapFirstAdmin(" ", "first.admin@example.test", "+15555550123", TEST_PASSWORD));
        IllegalArgumentException malformedEmail = assertThrows(IllegalArgumentException.class,
                () -> service.bootstrapFirstAdmin("First Admin", "not-an-email", "+15555550123", TEST_PASSWORD));
        IllegalArgumentException shortPassword = assertThrows(IllegalArgumentException.class,
                () -> service.bootstrapFirstAdmin("First Admin", "first.admin@example.test", "+15555550123", "short"));

        assertTrue(missing.getMessage().contains("MEALISTA_ADMIN_NAME"));
        assertTrue(malformedEmail.getMessage().contains("MEALISTA_ADMIN_EMAIL"));
        assertTrue(shortPassword.getMessage().contains("MEALISTA_ADMIN_PASSWORD"));
        verify(roles, never()).findByNameForUpdate(any());
        verify(users, never()).saveAndFlush(any(User.class));
    }

    @Test
    void rejectsAnEmailOrPhoneAlreadyUsedByAnotherAccount() {
        when(users.existsByEmailIgnoreCase("first.admin@example.test")).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> service.bootstrapFirstAdmin(
                "First Admin", "first.admin@example.test", "+15555550123", TEST_PASSWORD));
        verify(users, never()).saveAndFlush(any(User.class));
    }
}
