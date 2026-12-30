package com.fooddelivery.service.payment;

import java.math.BigDecimal;

/** Local payment authorization boundary; demo implementations never contact a provider. */
public interface PaymentGateway {
    boolean authorize(BigDecimal amount);
}
