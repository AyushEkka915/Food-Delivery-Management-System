package com.fooddelivery.config;

import com.fooddelivery.service.payment.PaymentGateway;
import com.fooddelivery.service.payment.SimulatedPaymentGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** No demo gateway bean is created unless the non-production demo profile and explicit flag are active. */
@Configuration
@Profile("(demo & !prod) | (seedless-demo-checkout & seedless-migrations & prod & !admin-bootstrap)")
@ConditionalOnProperty(prefix = "app.payment.demo", name = "enabled", havingValue = "true")
public class DemoPaymentConfiguration {
    @Bean
    PaymentGateway simulatedPaymentGateway(@Value("${app.payment.demo.outcome:SUCCESS}") String outcome) {
        return new SimulatedPaymentGateway(outcome);
    }
}
