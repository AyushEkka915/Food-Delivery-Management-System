package com.fooddelivery.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class CheckoutIdempotencyTest {
    private static final String FINGERPRINT = "a".repeat(64);
    private final User customer = new User();
    private final Order order = new Order();

    @Test
    void acceptsPrintableAsciiKeyAndLowercaseSha256Fingerprint() {
        CheckoutIdempotency record = CheckoutIdempotency.create(customer, "checkout-key-01", FINGERPRINT, order);

        assertEquals("checkout-key-01", record.getIdempotencyKey());
        assertEquals(FINGERPRINT, record.getRequestFingerprint());
        assertEquals(customer, record.getCustomer());
        assertEquals(order, record.getOrder());
    }

    @Test
    void acceptsMaximumLengthPrintableAsciiKey() {
        String key = "x".repeat(64);

        assertEquals(key, CheckoutIdempotency.create(customer, key, FINGERPRINT, order).getIdempotencyKey());
    }

    @Test
    void rejectsInvalidKeys() {
        for (String key : new String[] {"", "   ", "x".repeat(65), "has\nnewline", "non-ascii-\u00e9"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> CheckoutIdempotency.create(customer, key, FINGERPRINT, order));
        }
    }

    @Test
    void rejectsMissingKey() {
        assertThrows(NullPointerException.class,
                () -> CheckoutIdempotency.create(customer, null, FINGERPRINT, order));
    }

    @Test
    void rejectsFingerprintsThatAreNotExactlyLowercaseSha256Hex() {
        for (String fingerprint : new String[] {"a".repeat(63), "A".repeat(64), "g".repeat(64)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> CheckoutIdempotency.create(customer, "valid-key", fingerprint, order));
        }
    }

    @Test
    void rejectsMissingFingerprint() {
        assertThrows(NullPointerException.class,
                () -> CheckoutIdempotency.create(customer, "valid-key", null, order));
    }

    @Test
    void rejectsMissingCustomerOrOrder() {
        assertThrows(NullPointerException.class,
                () -> CheckoutIdempotency.create(null, "valid-key", FINGERPRINT, order));
        assertThrows(NullPointerException.class,
                () -> CheckoutIdempotency.create(customer, "valid-key", FINGERPRINT, null));
    }
}
