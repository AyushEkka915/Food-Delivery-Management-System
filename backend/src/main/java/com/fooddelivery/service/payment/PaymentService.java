package com.fooddelivery.service.payment;

import com.fooddelivery.exception.ApiException;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class PaymentService {
    private final ObjectProvider<PaymentGateway> gatewayProvider;

    public PaymentService(ObjectProvider<PaymentGateway> gatewayProvider) {
        this.gatewayProvider = Objects.requireNonNull(gatewayProvider);
    }

    public void authorizeDemoPayment(BigDecimal amount) {
        PaymentGateway gateway = gatewayProvider.getIfAvailable();
        if (gateway == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DEMO_PAYMENT_UNAVAILABLE",
                    "Simulated checkout is unavailable outside the explicitly enabled demo profile");
        }
        if (!gateway.authorize(amount)) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "DEMO_PAYMENT_FAILED",
                    "The server-configured demo payment was declined; no order was placed");
        }
    }
}
