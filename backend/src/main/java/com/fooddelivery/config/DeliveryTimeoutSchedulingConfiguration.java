package com.fooddelivery.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@Profile("!admin-bootstrap & !first-admin-bootstrap-test")
@EnableScheduling
public class DeliveryTimeoutSchedulingConfiguration { }
