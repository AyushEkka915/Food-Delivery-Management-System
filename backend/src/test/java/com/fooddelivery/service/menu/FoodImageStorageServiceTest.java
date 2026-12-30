package com.fooddelivery.service.menu;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

class FoodImageStorageServiceTest {
    @TempDir Path temporaryDirectory;
    private RestaurantRepository restaurants;
    private FoodImageStorageService service;
    private final AuthenticatedUser owner = owner(27L);

    @BeforeEach
    void setUp() {
        restaurants = mock(RestaurantRepository.class);
        service = new FoodImageStorageService(restaurants, temporaryDirectory.toString());
    }

    @Test
    void rejectsUnsupportedOrSpoofedImageContent() {
        Restaurant approvedRestaurant = restaurant(71L, RestaurantStatus.APPROVED);
        when(restaurants.findByOwner_Id(27L)).thenReturn(Optional.of(approvedRestaurant));
        MockMultipartFile invalid = new MockMultipartFile("image", "meal.png", "image/png",
                "this is not an image".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        ApiException error = assertThrows(ApiException.class, () -> service.storeForOwner(invalid, owner));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        assertEquals("INVALID_FOOD_IMAGE", error.getCode());
    }

    @Test
    void rejectsImagesOverFiveMegabytes() {
        Restaurant approvedRestaurant = restaurant(71L, RestaurantStatus.APPROVED);
        when(restaurants.findByOwner_Id(27L)).thenReturn(Optional.of(approvedRestaurant));
        MockMultipartFile oversized = new MockMultipartFile("image", "meal.jpg", "image/jpeg",
                new byte[(int) FoodImageStorageService.MAX_IMAGE_BYTES + 1]);

        ApiException error = assertThrows(ApiException.class, () -> service.storeForOwner(oversized, owner));

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.getStatus());
        assertEquals("FOOD_IMAGE_TOO_LARGE", error.getCode());
    }

    @Test
    void storesValidatedPngUnderTheOwnersPersistentDirectoryAndReturnsItsRelativeUrl() throws Exception {
        Restaurant approvedRestaurant = restaurant(71L, RestaurantStatus.APPROVED);
        when(restaurants.findByOwner_Id(27L)).thenReturn(Optional.of(approvedRestaurant));
        byte[] png = pngBytes();

        var result = service.storeForOwner(new MockMultipartFile("image", "../../original.png", "text/plain", png), owner);

        assertTrue(result.imageUrl().matches("/uploads/food/71/[0-9a-fA-F-]{36}\\.png"));
        assertEquals("image/png", result.contentType());
        Path stored = temporaryDirectory.resolve("71").resolve(result.imageUrl().substring(result.imageUrl().lastIndexOf('/') + 1));
        assertArrayEquals(png, Files.readAllBytes(stored));
    }

    @Test
    void refusesPendingRestaurantAndMissingOwnerProfile() {
        Restaurant pendingRestaurant = restaurant(71L, RestaurantStatus.PENDING);
        when(restaurants.findByOwner_Id(27L)).thenReturn(Optional.of(pendingRestaurant));
        MockMultipartFile file = new MockMultipartFile("image", "meal.png", "image/png", pngBytes());
        ApiException pending = assertThrows(ApiException.class, () -> service.storeForOwner(file, owner));
        assertEquals(HttpStatus.FORBIDDEN, pending.getStatus());

        when(restaurants.findByOwner_Id(27L)).thenReturn(Optional.empty());
        ApiException missing = assertThrows(ApiException.class, () -> service.storeForOwner(file, owner));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatus());
    }

    private static byte[] pngBytes() {
        try {
            BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static Restaurant restaurant(Long id, RestaurantStatus status) {
        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getId()).thenReturn(id);
        when(restaurant.getStatus()).thenReturn(status);
        return restaurant;
    }

    private static AuthenticatedUser owner(Long id) {
        Role role = mock(Role.class);
        when(role.getName()).thenReturn("RESTAURANT");
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getEmail()).thenReturn("owner@example.com");
        when(user.getPasswordHashForAuthentication()).thenReturn("test-hash");
        when(user.getRoles()).thenReturn(Set.of(role));
        return AuthenticatedUser.from(user);
    }

}
