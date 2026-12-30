package com.fooddelivery.service.payment;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;

/** Fixed server-side demo outcome. No client payment data or network calls are involved. */
public final class SimulatedPaymentGateway implements PaymentGateway {
    private final boolean succeeds;

    public SimulatedPaymentGateway(String configuredOutcome) {
        String outcome = Objects.requireNonNull(configuredOutcome, "demo payment outcome is required")
                .trim().toUpperCase(Locale.ROOT);
        if (!outcome.equals("SUCCESS") && !outcome.equals("FAILURE")) {
            throw new IllegalArgumentException("Demo payment outcome must be SUCCESS or FAILURE");
        }
        this.succeeds = outcome.equals("SUCCESS");
    }

    @Override
    public boolean authorize(BigDecimal amount) {
        Objects.requireNonNull(amount, "amount is required");
        return succeeds;
    }
}
