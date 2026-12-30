package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.DeliveryPartnerAvailabilityRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerLocationRequest;
import com.fooddelivery.dto.delivery.DeliveryPartnerPresenceResponse;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.LocationRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeliveryPartnerPresenceService {
    private static final String APPROVED = "APPROVED";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final DeliveryPartnerRepository partnerRepository;
    private final LocationRepository locationRepository;
    private final DeliveryPartnerProperties properties;
    private final Clock clock;

    public DeliveryPartnerPresenceService(DeliveryPartnerRepository partnerRepository,
            LocationRepository locationRepository, DeliveryPartnerProperties properties, Clock clock) {
        this.partnerRepository = partnerRepository;
        this.locationRepository = locationRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DeliveryPartnerPresenceResponse get(AuthenticatedUser principal) {
        return response(findPartner(principal));
    }

    @Transactional
    public DeliveryPartnerPresenceResponse updateLocation(DeliveryPartnerLocationRequest request,
            AuthenticatedUser principal) {
        DeliveryPartner partner = findLockedPartner(principal);
        requireApprovedActive(partner);
        LocalDateTime now = now();
        String locationName = "mealista-delivery-partner-" + partner.getId() + "-current";
        Location location = locationRepository.findByName(locationName).orElseGet(() ->
                locationRepository.save(Location.deliveryPartnerCurrent(locationName,
                        request.latitude(), request.longitude())));
        location.updateCoordinates(request.latitude(), request.longitude());
        partner.updateCurrentLocation(location, now);
        partnerRepository.save(partner);
        return response(partner);
    }

    @Transactional
    public DeliveryPartnerPresenceResponse updateAvailability(DeliveryPartnerAvailabilityRequest request,
            AuthenticatedUser principal) {
        DeliveryPartner partner = findLockedPartner(principal);
        requireActive(partner);
        if (Boolean.TRUE.equals(request.available())) {
            requireApprovedActive(partner);
            if (!isFresh(partner)) {
                throw new ApiException(HttpStatus.CONFLICT, "DELIVERY_PARTNER_LOCATION_STALE",
                        "Update your current location before going online");
            }
            partner.setAvailable(true);
        } else {
            partner.setAvailable(false);
        }
        partnerRepository.save(partner);
        return response(partner);
    }

    private DeliveryPartner findPartner(AuthenticatedUser principal) {
        long userId = userId(principal);
        DeliveryPartner partner = partnerRepository.findByUser_Id(userId)
                .orElseThrow(DeliveryPartnerPresenceService::profileNotFound);
        requireActive(partner);
        return partner;
    }

    private DeliveryPartner findLockedPartner(AuthenticatedUser principal) {
        long userId = userId(principal);
        DeliveryPartner partner = partnerRepository.findByUserIdForUpdate(userId)
                .orElseThrow(DeliveryPartnerPresenceService::profileNotFound);
        requireActive(partner);
        return partner;
    }

    private static void requireApprovedActive(DeliveryPartner partner) {
        requireActive(partner);
        if (!APPROVED.equals(partner.getStatus())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_APPROVED",
                    "An approved delivery-partner profile is required");
        }
    }

    private static void requireActive(DeliveryPartner partner) {
        if (partner.getUser() == null || partner.getUser().getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
    }

    private static long userId(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        }
        return principal.getUserId();
    }

    private boolean isFresh(DeliveryPartner partner) {
        if (partner.getCurrentLocation() == null || partner.getCurrentLocation().getLatitude() == null
                || partner.getCurrentLocation().getLongitude() == null || partner.getLocationUpdatedAt() == null) {
            return false;
        }
        LocalDateTime current = now();
        return !partner.getLocationUpdatedAt().isBefore(current.minusSeconds(properties.getLocationMaxAgeSeconds()))
                && !partner.getLocationUpdatedAt().isAfter(current);
    }

    private DeliveryPartnerPresenceResponse response(DeliveryPartner partner) {
        Location location = partner.getCurrentLocation();
        boolean set = location != null && location.getLatitude() != null && location.getLongitude() != null;
        return new DeliveryPartnerPresenceResponse(partner.getStatus(), partner.isAvailable(), set,
                set ? location.getLatitude() : null, set ? location.getLongitude() : null,
                partner.getLocationUpdatedAt(), isFresh(partner));
    }

    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE); }

    private static ApiException profileNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "DELIVERY_PARTNER_NOT_FOUND",
                "Delivery-partner profile was not found");
    }
}
