package com.fooddelivery.dto.admin;

import com.fooddelivery.entity.enums.DeliveryPartnerStatus;
import jakarta.validation.constraints.NotNull;

public record AdminDeliveryPartnerStatusRequest(@NotNull DeliveryPartnerStatus status) { }
