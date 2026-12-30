package com.fooddelivery.service.admin;

import com.fooddelivery.dto.admin.AdminDeliveryPartnerSummaryResponse;
import com.fooddelivery.dto.common.PageResponse;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.enums.DeliveryPartnerStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.security.AuthenticatedUser;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminDeliveryPartnerService {
    private static final int MAX_PAGE_SIZE = 100;

    private final DeliveryPartnerRepository deliveryPartnerRepository;

    public AdminDeliveryPartnerService(DeliveryPartnerRepository deliveryPartnerRepository) {
        this.deliveryPartnerRepository = deliveryPartnerRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminDeliveryPartnerSummaryResponse> getPendingPartners(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page must be nonnegative and size must be between 1 and 100");
        }
        return PageResponse.from(deliveryPartnerRepository.findByStatus(
                DeliveryPartnerStatus.PENDING.name(), PageRequest.of(page, size)).map(this::toResponse));
    }

    @Transactional
    public AdminDeliveryPartnerSummaryResponse updateStatus(Long partnerId, DeliveryPartnerStatus nextStatus,
            AuthenticatedUser administrator) {
        DeliveryPartner partner = deliveryPartnerRepository.findByIdForUpdate(partnerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_PARTNER_NOT_FOUND",
                        "Delivery partner was not found"));
        if (administrator.getUserId().equals(partner.getUser().getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CANNOT_MANAGE_OWN_DELIVERY_PARTNER_PROFILE",
                    "Administrators cannot change the status of their own delivery-partner profile");
        }
        if (!partner.canTransitionStatusTo(nextStatus)) {
            throw new ApiException(HttpStatus.CONFLICT, "INVALID_DELIVERY_PARTNER_STATUS_TRANSITION",
                    "Only pending delivery-partner profiles can be approved or rejected");
        }
        partner.transitionStatusTo(nextStatus);
        return toResponse(partner);
    }

    private AdminDeliveryPartnerSummaryResponse toResponse(DeliveryPartner partner) {
        return new AdminDeliveryPartnerSummaryResponse(partner.getId(), partner.getUser().getId(),
                partner.getUser().getName(), partner.getUser().getEmail(), partner.getUser().getPhone(),
                partner.getVehicleType(), partner.getVehicleNumber(), partner.getStatus(), partner.isAvailable());
    }
}
