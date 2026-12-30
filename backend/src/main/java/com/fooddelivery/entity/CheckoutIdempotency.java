package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Objects;

/**
 * A committed successful checkout replay record. Persist this entity in the
 * same transaction as its Order; never commit a standalone processing record.
 */
@Entity
@Table(name = "checkout_idempotency", uniqueConstraints = {
        @UniqueConstraint(name = "uk_checkout_idem_customer_key",
                columnNames = {"customer_id", "idempotency_key"}),
        @UniqueConstraint(name = "uk_checkout_idem_order", columnNames = "order_id")
})
public class CheckoutIdempotency extends CreatedOnlyEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false, updatable = false)
    private User customer;

    @Column(name = "idempotency_key", nullable = false, length = 64, updatable = false,
            columnDefinition = "VARCHAR(64)")
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false,
            columnDefinition = "CHAR(64)")
    private String requestFingerprint;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    protected CheckoutIdempotency() { }

    public static CheckoutIdempotency create(User customer, String idempotencyKey,
            String requestFingerprint, Order order) {
        CheckoutIdempotency record = new CheckoutIdempotency();
        record.customer = Objects.requireNonNull(customer, "customer is required");
        record.idempotencyKey = validateKey(idempotencyKey);
        record.requestFingerprint = validateFingerprint(requestFingerprint);
        record.order = Objects.requireNonNull(order, "order is required");
        return record;
    }

    private static String validateKey(String key) {
        Objects.requireNonNull(key, "idempotencyKey is required");
        if (key.isBlank() || key.length() > 64 || key.chars().anyMatch(c -> c < 0x20 || c > 0x7e)) {
            throw new IllegalArgumentException("idempotencyKey must contain 1-64 printable ASCII characters");
        }
        return key;
    }

    private static String validateFingerprint(String fingerprint) {
        Objects.requireNonNull(fingerprint, "requestFingerprint is required");
        if (!fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("requestFingerprint must be a lowercase SHA-256 hexadecimal digest");
        }
        return fingerprint;
    }

    public User getCustomer() { return customer; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public Order getOrder() { return order; }
}
