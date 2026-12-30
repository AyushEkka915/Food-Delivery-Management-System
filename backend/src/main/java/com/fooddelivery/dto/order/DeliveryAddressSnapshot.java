package com.fooddelivery.dto.order;

import com.fooddelivery.entity.Address;
import com.fooddelivery.entity.Location;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Immutable address values captured when an order is placed. */
public record DeliveryAddressSnapshot(
        String label,
        String line1,
        String line2,
        String city,
        String pincode,
        BigDecimal latitude,
        BigDecimal longitude,
        Long locationId,
        String locationName) {

    public DeliveryAddressSnapshot {
        Objects.requireNonNull(label, "label is required");
        Objects.requireNonNull(line1, "line1 is required");
        Objects.requireNonNull(city, "city is required");
        Objects.requireNonNull(pincode, "pincode is required");
    }

    /** Call while the address and its optional location are available in the transaction. */
    public static DeliveryAddressSnapshot fromAddress(Address address) {
        Objects.requireNonNull(address, "address is required");
        Location location = address.getLocation();
        return new DeliveryAddressSnapshot(address.getLabel(), address.getLine1(), address.getLine2(),
                address.getCity(), address.getPincode(), address.getLatitude(), address.getLongitude(),
                location == null ? null : location.getId(), location == null ? null : location.getName());
    }

    /** Convert to flat JSON-compatible scalar values; absent optional values are omitted. */
    public Map<String, Object> toJsonMap() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("label", label);
        values.put("line1", line1);
        putIfPresent(values, "line2", line2);
        values.put("city", city);
        values.put("pincode", pincode);
        putIfPresent(values, "latitude", latitude);
        putIfPresent(values, "longitude", longitude);
        putIfPresent(values, "locationId", locationId);
        putIfPresent(values, "locationName", locationName);
        return Collections.unmodifiableMap(values);
    }

    public static DeliveryAddressSnapshot fromJsonMap(Map<String, Object> values) {
        Objects.requireNonNull(values, "address snapshot is required");
        return new DeliveryAddressSnapshot(requiredString(values, "label"), requiredString(values, "line1"),
                optionalString(values, "line2"), requiredString(values, "city"), requiredString(values, "pincode"),
                decimal(values.get("latitude"), "latitude"), decimal(values.get("longitude"), "longitude"),
                longValue(values.get("locationId"), "locationId"), optionalString(values, "locationName"));
    }

    private static void putIfPresent(Map<String, Object> values, String key, Object value) {
        if (value != null) values.put(key, value);
    }

    private static String requiredString(Map<String, Object> values, String key) {
        String value = optionalString(values, key);
        if (value == null) throw new IllegalArgumentException("address snapshot is missing " + key);
        return value;
    }

    private static String optionalString(Map<String, Object> values, String key) {
        Object value = values.get(key);
        if (value == null) return null;
        if (value instanceof String text) return text;
        throw new IllegalArgumentException("address snapshot field " + key + " must be a string");
    }

    private static BigDecimal decimal(Object value, String key) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) return new BigDecimal(number.toString());
        throw new IllegalArgumentException("address snapshot field " + key + " must be numeric");
    }

    private static Long longValue(Object value, String key) {
        if (value == null) return null;
        if (value instanceof Number number) return number.longValue();
        throw new IllegalArgumentException("address snapshot field " + key + " must be numeric");
    }
}
