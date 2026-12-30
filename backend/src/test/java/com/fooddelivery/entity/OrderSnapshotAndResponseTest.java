package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fooddelivery.dto.order.DeliveryAddressSnapshot;
import com.fooddelivery.dto.order.OrderResponse;
import com.fooddelivery.mapper.OrderResponseMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OrderSnapshotAndResponseTest {
    @Test
    void addressSnapshotCapturesAddressFieldsAndOmitsAbsentOptionalValues() {
        Address address = Address.create(new User(), null, "Home", "8 Main Road", null,
                "Ranchi", "834001", null, null, true);

        DeliveryAddressSnapshot snapshot = DeliveryAddressSnapshot.fromAddress(address);
        Map<String, Object> json = snapshot.toJsonMap();

        assertEquals("Home", snapshot.label());
        assertEquals("8 Main Road", json.get("line1"));
        assertEquals("Ranchi", json.get("city"));
        assertEquals("834001", json.get("pincode"));
        assertTrue(!json.containsKey("line2"));
        assertTrue(!json.containsKey("latitude"));
        assertTrue(!json.containsKey("locationId"));
        assertThrows(UnsupportedOperationException.class, () -> json.put("city", "Changed"));
    }

    @Test
    void snapshotRestoresOptionalCoordinateAndLocationValuesFromJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("label", "Work");
        json.put("line1", "1 Market Street");
        json.put("line2", "Suite 4");
        json.put("city", "Ranchi");
        json.put("pincode", "834001");
        json.put("latitude", new BigDecimal("23.344100"));
        json.put("longitude", new BigDecimal("85.309600"));
        json.put("locationId", 12L);
        json.put("locationName", "Central Market");

        DeliveryAddressSnapshot snapshot = DeliveryAddressSnapshot.fromJsonMap(json);

        assertEquals("Suite 4", snapshot.line2());
        assertEquals(new BigDecimal("23.344100"), snapshot.latitude());
        assertEquals(new BigDecimal("85.309600"), snapshot.longitude());
        assertEquals(12L, snapshot.locationId());
        assertEquals("Central Market", snapshot.locationName());
    }

    @Test
    void orderCopiesAddressSnapshotAndReturnsAnUnmodifiableMap() {
        List<String> sourceLines = new java.util.ArrayList<>(List.of("8 Main Road"));
        Map<String, Object> source = new LinkedHashMap<>(Map.of(
                "label", "Home", "line1", "8 Main Road", "city", "Ranchi", "pincode", "834001",
                "addressLines", sourceLines));
        Order order = order(source);
        source.put("city", "Changed outside");
        sourceLines.add("Changed outside");

        assertEquals("Ranchi", order.getAddressSnapshot().get("city"));
        assertThrows(UnsupportedOperationException.class,
                () -> order.getAddressSnapshot().put("city", "Changed through getter"));
        @SuppressWarnings("unchecked")
        List<String> returnedLines = (List<String>) order.getAddressSnapshot().get("addressLines");
        assertEquals(List.of("8 Main Road"), returnedLines);
        assertThrows(UnsupportedOperationException.class, () -> returnedLines.add("Changed through getter"));
    }

    @Test
    void mapsOrderItemSnapshotValuesWithoutUsingCurrentFoodItemNameOrPrice() {
        Order order = order(addressMap());
        FoodItem liveItem = FoodItem.create(new Restaurant(), new FoodCategory(), "Renamed item", null,
                new BigDecimal("99.99"), true, 4, 15, null);
        OrderItem orderItem = OrderItem.create(order, liveItem, "Original item name",
                new BigDecimal("12.50"), 2, new BigDecimal("25.00"), "No onions");

        OrderResponse response = OrderResponseMapper.toResponse(order, List.of(orderItem), null);

        assertEquals("Original item name", response.items().getFirst().name());
        assertEquals(new BigDecimal("12.50"), response.items().getFirst().unitPrice());
        assertEquals(2, response.items().getFirst().quantity());
        assertEquals(new BigDecimal("25.00"), response.items().getFirst().lineTotal());
        assertEquals("No onions", response.items().getFirst().notes());
    }

    @Test
    void preservesOrderMoneyAndMapsOptionalCodPaymentStatus() {
        Order order = order(addressMap());
        FoodItem item = FoodItem.create(new Restaurant(), new FoodCategory(), "Dish", null,
                new BigDecimal("8.25"), true, 3, 10, null);
        OrderItem orderItem = OrderItem.create(order, item, "Dish at order time",
                new BigDecimal("8.25"), 2, new BigDecimal("16.50"), null);

        OrderResponse withoutPayment = OrderResponseMapper.toResponse(order, List.of(orderItem), null);

        assertEquals(new BigDecimal("16.50"), withoutPayment.subtotal());
        assertEquals(new BigDecimal("0.00"), withoutPayment.deliveryFee());
        assertEquals(new BigDecimal("0.00"), withoutPayment.tax());
        assertEquals(new BigDecimal("0.00"), withoutPayment.discount());
        assertEquals(new BigDecimal("16.50"), withoutPayment.total());
        assertEquals("COD", withoutPayment.paymentMethod());
        assertNull(withoutPayment.paymentStatus());

        Payment payment = Payment.create(order, "COD", "cod:ORDER-TEST-1",
                new BigDecimal("16.50"), "COD");
        OrderResponse withPayment = OrderResponseMapper.toResponse(order, List.of(orderItem), payment);
        assertEquals("PENDING", withPayment.paymentStatus());
    }

    private static Order order(Map<String, Object> addressSnapshot) {
        return Order.create("ORDER-TEST-1", new User(), new Restaurant(), null, addressSnapshot,
                null, new BigDecimal("16.50"), new BigDecimal("16.50"), "COD");
    }

    private static Map<String, Object> addressMap() {
        return new DeliveryAddressSnapshot("Home", "8 Main Road", null, "Ranchi", "834001",
                null, null, null, null).toJsonMap();
    }
}
