package com.fooddelivery.service.admin;

import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.repository.RoleRepository;
import com.fooddelivery.repository.UserRepository;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FirstAdminBootstrapService {
    private static final String ADMIN_ROLE = "ADMIN";

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public FirstAdminBootstrapService(RoleRepository roleRepository, UserRepository userRepository,
            PasswordEncoder passwordEncoder) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public void bootstrapFirstAdmin(String name, String email, String phone, String password) {
        BootstrapInput input = validate(name, email, phone, password);

        // Locking the seeded role serializes concurrent bootstrap attempts across app instances.
        Role adminRole = roleRepository.findByNameForUpdate(ADMIN_ROLE)
                .orElseThrow(() -> new IllegalStateException("The ADMIN role is missing; bootstrap was not performed."));
        if (userRepository.countUsersByRoleName(ADMIN_ROLE) > 0) {
            throw new IllegalStateException("An Admin account already exists; bootstrap was refused.");
        }
        if (userRepository.existsByEmailIgnoreCase(input.email()) || userRepository.existsByPhone(input.phone())) {
            throw new IllegalStateException("The supplied Admin email or phone is already assigned to an account.");
        }

        String passwordHash = passwordEncoder.encode(input.password());
        userRepository.saveAndFlush(User.provisionAdminAccount(
                input.name(), input.email(), input.phone(), passwordHash, adminRole));
    }

    private static BootstrapInput validate(String name, String email, String phone, String password) {
        String cleanName = required(name, "MEALISTA_ADMIN_NAME");
        String cleanEmail = required(email, "MEALISTA_ADMIN_EMAIL").toLowerCase(Locale.ROOT);
        String cleanPhone = required(phone, "MEALISTA_ADMIN_PHONE");
        if (password == null || password.isBlank()) throw invalid("MEALISTA_ADMIN_PASSWORD");
        String cleanPassword = password;

        if (cleanName.length() > 120) throw invalid("MEALISTA_ADMIN_NAME");
        if (cleanEmail.length() > 190 || !cleanEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw invalid("MEALISTA_ADMIN_EMAIL");
        }
        if (cleanPhone.length() > 20) throw invalid("MEALISTA_ADMIN_PHONE");
        if (cleanPassword.length() < 8 || cleanPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw invalid("MEALISTA_ADMIN_PASSWORD");
        }
        return new BootstrapInput(cleanName, cleanEmail, cleanPhone, cleanPassword);
    }

    private static String required(String value, String variableName) {
        if (value == null || value.isBlank()) throw invalid(variableName);
        return value.trim();
    }

    private static IllegalArgumentException invalid(String variableName) {
        return new IllegalArgumentException("Invalid or missing bootstrap value for " + variableName + ".");
    }

    private record BootstrapInput(String name, String email, String phone, String password) { }
}
