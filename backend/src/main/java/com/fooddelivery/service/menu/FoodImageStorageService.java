package com.fooddelivery.service.menu;

import com.fooddelivery.dto.menu.FoodImageUploadResponse;
import com.fooddelivery.entity.Restaurant;
import com.fooddelivery.entity.enums.RestaurantStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.RestaurantRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FoodImageStorageService {
    public static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    private static final int MAX_IMAGE_DIMENSION = 6000;
    private static final long MAX_IMAGE_PIXELS = 25_000_000L;

    private final RestaurantRepository restaurantRepository;
    private final Path storageRoot;

    public FoodImageStorageService(RestaurantRepository restaurantRepository,
            @Value("${mealista.uploads.food-images-directory:./uploads/food-images}") String storageDirectory) {
        this.restaurantRepository = restaurantRepository;
        this.storageRoot = Path.of(storageDirectory).toAbsolutePath().normalize();
    }

    public FoodImageUploadResponse storeForOwner(MultipartFile upload, AuthenticatedUser principal) {
        Restaurant restaurant = restaurantRepository.findByOwner_Id(principal.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND",
                        "You do not have a registered restaurant"));
        if (restaurant.getStatus() != RestaurantStatus.APPROVED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "RESTAURANT_NOT_APPROVED",
                    "Restaurant approval is required before uploading menu images");
        }
        if (upload == null || upload.isEmpty()) {
            throw invalidImage("Choose a food image to upload");
        }
        if (upload.getSize() > MAX_IMAGE_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FOOD_IMAGE_TOO_LARGE",
                    "Food images must be 5 MB or smaller");
        }

        final byte[] bytes;
        try {
            bytes = upload.getBytes();
        } catch (IOException exception) {
            throw invalidImage("The selected image could not be read");
        }
        if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FOOD_IMAGE_TOO_LARGE",
                    "Food images must be 5 MB or smaller");
        }

        ImageFormat format = detectAndValidate(bytes);
        Path restaurantDirectory = storageRoot.resolve(String.valueOf(restaurant.getId())).normalize();
        if (!restaurantDirectory.startsWith(storageRoot)) {
            throw invalidImage("The image could not be stored safely");
        }
        String filename = UUID.randomUUID() + format.extension;
        Path destination = restaurantDirectory.resolve(filename).normalize();
        if (!destination.startsWith(restaurantDirectory)) {
            throw invalidImage("The image could not be stored safely");
        }
        try {
            Files.createDirectories(restaurantDirectory);
            Files.write(destination, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "FOOD_IMAGE_STORAGE_FAILED",
                    "The image could not be saved. Please try again.");
        }
        return new FoodImageUploadResponse("/uploads/food/" + restaurant.getId() + "/" + filename,
                format.contentType);
    }

    private static ImageFormat detectAndValidate(byte[] bytes) {
        if (isPng(bytes)) {
            validateWithImageIo(bytes, "png");
            return new ImageFormat(".png", "image/png");
        }
        if (isJpeg(bytes)) {
            validateWithImageIo(bytes, "jpeg");
            return new ImageFormat(".jpg", "image/jpeg");
        }
        if (isWebp(bytes)) {
            validateWebp(bytes);
            return new ImageFormat(".webp", "image/webp");
        }
        throw invalidImage("Only valid JPG, JPEG, PNG or WEBP image files are supported");
    }

    private static void validateWithImageIo(byte[] bytes, String expectedFormat) {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (stream == null) throw invalidImage("The selected file is not a valid image");
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalidImage("The selected file is not a valid image");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                String actualFormat = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!actualFormat.equals(expectedFormat) && !(expectedFormat.equals("jpeg") && actualFormat.equals("jpg"))) {
                    throw invalidImage("The image contents do not match a supported image format");
                }
                validateDimensions(reader.getWidth(0), reader.getHeight(0));
                if (reader.read(0) == null) throw invalidImage("The selected file is not a valid image");
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof ApiException apiException) throw apiException;
            throw invalidImage("The selected file is not a valid image");
        }
    }

    private static void validateWebp(byte[] bytes) {
        if (bytes.length < 30 || readAscii(bytes, 0, 4).equals("RIFF") == false
                || !readAscii(bytes, 8, 4).equals("WEBP") || readLe32(bytes, 4) != bytes.length - 8L) {
            throw invalidImage("The selected WEBP file is incomplete or invalid");
        }
        int offset = 12;
        int width = 0;
        int height = 0;
        boolean imageChunkFound = false;
        while (offset + 8 <= bytes.length) {
            String chunk = readAscii(bytes, offset, 4);
            long chunkSize = readLe32(bytes, offset + 4);
            long dataStart = offset + 8L;
            long dataEnd = dataStart + chunkSize;
            if (chunkSize > Integer.MAX_VALUE || dataEnd > bytes.length) {
                throw invalidImage("The selected WEBP file is incomplete or invalid");
            }
            int start = (int) dataStart;
            int size = (int) chunkSize;
            if (chunk.equals("VP8 ")) {
                if (size < 10 || (bytes[start] & 1) != 0 || (bytes[start + 3] & 0xff) != 0x9d
                        || (bytes[start + 4] & 0xff) != 0x01 || (bytes[start + 5] & 0xff) != 0x2a) {
                    throw invalidImage("The selected WEBP image frame is invalid");
                }
                width = readLe16(bytes, start + 6) & 0x3fff;
                height = readLe16(bytes, start + 8) & 0x3fff;
                imageChunkFound = true;
            } else if (chunk.equals("VP8L")) {
                if (size < 5 || (bytes[start] & 0xff) != 0x2f) {
                    throw invalidImage("The selected WEBP image frame is invalid");
                }
                int b1 = bytes[start + 1] & 0xff, b2 = bytes[start + 2] & 0xff;
                int b3 = bytes[start + 3] & 0xff, b4 = bytes[start + 4] & 0xff;
                width = 1 + b1 + ((b2 & 0x3f) << 8);
                height = 1 + (b2 >>> 6) + (b3 << 2) + ((b4 & 0x0f) << 10);
                imageChunkFound = true;
            } else if (chunk.equals("VP8X")) {
                if (size < 10) throw invalidImage("The selected WEBP extended header is invalid");
                width = 1 + readLe24(bytes, start + 4);
                height = 1 + readLe24(bytes, start + 7);
            }
            long next = dataEnd + (chunkSize & 1L);
            if (next > bytes.length) throw invalidImage("The selected WEBP file is incomplete or invalid");
            offset = (int) next;
        }
        if (offset != bytes.length || !imageChunkFound) {
            throw invalidImage("The selected WEBP file has no complete image frame");
        }
        validateDimensions(width, height);
    }

    private static boolean isPng(byte[] bytes) {
        byte[] signature = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        if (bytes.length < signature.length) return false;
        for (int i = 0; i < signature.length; i++) if (bytes[i] != signature[i]) return false;
        return true;
    }

    private static boolean isJpeg(byte[] bytes) {
        return bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8
                && (bytes[2] & 0xff) == 0xff;
    }

    private static boolean isWebp(byte[] bytes) {
        return bytes.length >= 12 && readAscii(bytes, 0, 4).equals("RIFF") && readAscii(bytes, 8, 4).equals("WEBP");
    }

    private static void validateDimensions(int width, int height) {
        if (width < 1 || height < 1 || width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
                || (long) width * height > MAX_IMAGE_PIXELS) {
            throw invalidImage("Images must be no larger than 6000 × 6000 pixels");
        }
    }

    private static String readAscii(byte[] bytes, int offset, int length) {
        return new String(bytes, offset, length, java.nio.charset.StandardCharsets.US_ASCII);
    }
    private static long readLe32(byte[] b, int o) {
        return (b[o] & 0xffL) | ((b[o + 1] & 0xffL) << 8) | ((b[o + 2] & 0xffL) << 16) | ((b[o + 3] & 0xffL) << 24);
    }
    private static int readLe16(byte[] b, int o) { return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8); }
    private static int readLe24(byte[] b, int o) { return readLe16(b, o) | ((b[o + 2] & 0xff) << 16); }
    private static ApiException invalidImage(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FOOD_IMAGE", message);
    }

    private record ImageFormat(String extension, String contentType) { }
}
