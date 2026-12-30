package com.fooddelivery.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class RestaurantBusinessIdentityMigrationTest {
    @Test
    void standardAndSeedlessV7MigrationsAreIdenticalAndEnforceTheSameIdentity() throws IOException {
        String standard = resource("db/migration/V7__unique_restaurant_business_identity.sql");
        String seedless = resource("db/migration/seedless-install/V7__unique_restaurant_business_identity.sql");
        assertEquals(standard, seedless);
        assertTrue(standard.contains("UNIQUE (name, city, address_line)"));
        assertTrue(standard.contains("uk_restaurants_business_identity"));
    }

    private static String resource(String name) throws IOException {
        try (var stream = RestaurantBusinessIdentityMigrationTest.class.getClassLoader().getResourceAsStream(name)) {
            if (stream == null) throw new AssertionError("Missing migration " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
