package com.fooddelivery.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({DeliveryAssignmentProperties.class, DeliveryPartnerProperties.class})
public class DeliveryPropertiesConfiguration { }
