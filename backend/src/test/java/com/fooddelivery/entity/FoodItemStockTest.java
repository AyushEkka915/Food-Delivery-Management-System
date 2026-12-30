package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class FoodItemStockTest {
    @Test
    void deductsRequestedStock() {
        FoodItem item = foodItem(7);

        item.deductStock(3);

        assertEquals(4, item.getStockQuantity());
    }

    @Test
    void canDeductAllRemainingStock() {
        FoodItem item = foodItem(5);

        item.deductStock(5);

        assertEquals(0, item.getStockQuantity());
    }

    @Test
    void rejectsZeroQuantity() {
        FoodItem item = foodItem(5);

        assertThrows(IllegalArgumentException.class, () -> item.deductStock(0));
        assertEquals(5, item.getStockQuantity());
    }

    @Test
    void rejectsNegativeQuantity() {
        FoodItem item = foodItem(5);

        assertThrows(IllegalArgumentException.class, () -> item.deductStock(-1));
        assertEquals(5, item.getStockQuantity());
    }

    @Test
    void rejectsInsufficientStockWithoutChangingQuantity() {
        FoodItem item = foodItem(2);

        assertThrows(IllegalArgumentException.class, () -> item.deductStock(3));
        assertEquals(2, item.getStockQuantity());
    }

    @Test
    void restoresPositiveQuantityWithoutChangingAvailability() {
        FoodItem item = foodItem(4);
        item.changeAvailability(false);

        item.restoreStock(3);

        assertEquals(7, item.getStockQuantity());
        org.junit.jupiter.api.Assertions.assertFalse(item.isAvailable());
    }

    @Test
    void rejectsZeroAndNegativeRestoration() {
        FoodItem item = foodItem(4);

        assertThrows(IllegalArgumentException.class, () -> item.restoreStock(0));
        assertThrows(IllegalArgumentException.class, () -> item.restoreStock(-1));
        assertEquals(4, item.getStockQuantity());
    }

    @Test
    void rejectsStockRestorationThatWouldOverflow() {
        FoodItem item = foodItem(Integer.MAX_VALUE);

        assertThrows(IllegalArgumentException.class, () -> item.restoreStock(1));
        assertEquals(Integer.MAX_VALUE, item.getStockQuantity());
    }

    private static FoodItem foodItem(int stockQuantity) {
        return FoodItem.create(new Restaurant(), new FoodCategory(), "Test item", null,
                new BigDecimal("4.25"), true, stockQuantity, 10, null);
    }
}
