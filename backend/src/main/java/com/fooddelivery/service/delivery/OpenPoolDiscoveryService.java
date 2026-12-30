package com.fooddelivery.service.delivery;

import com.fooddelivery.config.DeliveryAssignmentProperties;
import com.fooddelivery.config.DeliveryPartnerProperties;
import com.fooddelivery.dto.delivery.OpenPoolDiscoveryResponse;
import com.fooddelivery.dto.delivery.OpenPoolOrderResponse;
import com.fooddelivery.entity.DeliveryPartner;
import com.fooddelivery.entity.Location;
import com.fooddelivery.entity.Role;
import com.fooddelivery.entity.User;
import com.fooddelivery.entity.enums.UserStatus;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.DeliveryAssignmentRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryPartnerRepository;
import com.fooddelivery.repository.OpenPoolCandidate;
import com.fooddelivery.repository.OpenPoolCandidateCursor;
import com.fooddelivery.repository.UserRepository;
import com.fooddelivery.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OpenPoolDiscoveryService {
    private static final String PARTNER_ROLE = "DELIVERY_PARTNER";
    private static final String APPROVED = "APPROVED";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");
    private static final int MAX_RAW_PAGES_PER_REQUEST = 5;

    private final UserRepository userRepository;
    private final DeliveryPartnerRepository partnerRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final DeliveryOrderPoolRepository poolRepository;
    private final GeographicDistanceCalculator distanceCalculator;
    private final OpenPoolDiscoveryCursorCodec cursorCodec;
    private final DeliveryAssignmentProperties assignmentProperties;
    private final DeliveryPartnerProperties partnerProperties;
    private final Clock clock;

    public OpenPoolDiscoveryService(UserRepository userRepository, DeliveryPartnerRepository partnerRepository,
            DeliveryAssignmentRepository assignmentRepository, DeliveryOrderPoolRepository poolRepository,
            GeographicDistanceCalculator distanceCalculator, OpenPoolDiscoveryCursorCodec cursorCodec,
            DeliveryAssignmentProperties assignmentProperties, DeliveryPartnerProperties partnerProperties, Clock clock) {
        this.userRepository = Objects.requireNonNull(userRepository);
        this.partnerRepository = Objects.requireNonNull(partnerRepository);
        this.assignmentRepository = Objects.requireNonNull(assignmentRepository);
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.distanceCalculator = Objects.requireNonNull(distanceCalculator);
        this.cursorCodec = Objects.requireNonNull(cursorCodec);
        this.assignmentProperties = Objects.requireNonNull(assignmentProperties);
        this.partnerProperties = Objects.requireNonNull(partnerProperties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public OpenPoolDiscoveryResponse discover(int page, int size, String continuationToken,
            AuthenticatedUser principal) {
        validatePagination(page, size);
        Instant capturedInstant = clock.instant();
        LocalDateTime now = LocalDateTime.ofInstant(capturedInstant, MARKET_ZONE);
        DeliveryPartner partner = loadEligiblePartner(principal, now);
        GeographicBoundingBox boundingBox = GeographicBoundingBox.aroundPartner(
                partner.getCurrentLocation().getLatitude().doubleValue(),
                partner.getCurrentLocation().getLongitude().doubleValue());

        long userId = principalUserId(principal);
        OpenPoolDiscoveryCursorCodec.DecodedCursor decoded = resolveCursor(page, size, continuationToken, userId);
        OpenPoolCandidateCursor cursor = decoded.cursor();
        int responsePage = decoded.page();
        List<OpenPoolOrderResponse> results = new ArrayList<>(size);
        boolean hasNext = false;

        for (int rawPage = 0; rawPage < MAX_RAW_PAGES_PER_REQUEST && results.size() < size; rawPage++) {
            List<OpenPoolCandidate> candidates = poolRepository.findNearbyOpenCandidates(boundingBox, now, cursor, size);
            if (candidates.isEmpty()) {
                break;
            }
            for (int candidateIndex = 0; candidateIndex < candidates.size(); candidateIndex++) {
                OpenPoolCandidate candidate = candidates.get(candidateIndex);
                // Advance from every raw candidate inspected, including candidates rejected by exact distance.
                cursor = OpenPoolCandidateCursor.after(candidate, cursor.upperBoundPoolId());
                double distance = distanceCalculator.distanceKm(
                        partner.getCurrentLocation().getLatitude().doubleValue(),
                        partner.getCurrentLocation().getLongitude().doubleValue(),
                        candidate.restaurantLatitude().doubleValue(), candidate.restaurantLongitude().doubleValue());
                if (distanceCalculator.isWithinRadiusKm(distance, candidate.radiusKm().doubleValue())) {
                    results.add(new OpenPoolOrderResponse(candidate.poolId(), BigDecimal.valueOf(distance)
                            .setScale(3, RoundingMode.HALF_UP), candidate.radiusKm(), candidate.releasedAt(),
                            candidate.expiresAt()));
                }
                if (results.size() == size) {
                    hasNext = candidateIndex + 1 < candidates.size() || candidates.size() == size;
                    break;
                }
            }
            if (results.size() == size) {
                break;
            }
            if (candidates.size() < size) {
                break;
            }
            if (rawPage == MAX_RAW_PAGES_PER_REQUEST - 1) {
                hasNext = true;
            }
        }

        String nextToken = hasNext ? cursorCodec.encode(cursor, responsePage + 1, size, userId) : null;
        return new OpenPoolDiscoveryResponse(results, responsePage, size, hasNext, nextToken);
    }

    private OpenPoolDiscoveryCursorCodec.DecodedCursor resolveCursor(
            int page, int size, String continuationToken, long userId) {
        if (page == 0) {
            if (continuationToken != null && !continuationToken.isBlank()) {
                throw invalidCursor();
            }
            Long highWater = poolRepository.findMaximumPoolId();
            return new OpenPoolDiscoveryCursorCodec.DecodedCursor(
                    OpenPoolCandidateCursor.firstPage(highWater), 0, size, userId);
        }
        if (continuationToken == null || continuationToken.isBlank()) {
            throw invalidCursor();
        }
        OpenPoolDiscoveryCursorCodec.DecodedCursor decoded = cursorCodec.decode(continuationToken);
        if (decoded.page() != page || decoded.pageSize() != size || decoded.userId() != userId) {
            throw invalidCursor();
        }
        return decoded;
    }

    private DeliveryPartner loadEligiblePartner(AuthenticatedUser principal, LocalDateTime now) {
        Long userId = principalUserId(principal);
        User user = userRepository.findByIdWithRoles(userId).orElseThrow(OpenPoolDiscoveryService::unauthenticated);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_INACTIVE", "An active account is required");
        }
        if (user.getRoles().stream().map(Role::getName).noneMatch(PARTNER_ROLE::equals)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_ROLE_REQUIRED",
                    "The authenticated account does not have the required role");
        }
        DeliveryPartner partner = partnerRepository.findByUser_Id(userId).orElseThrow(OpenPoolDiscoveryService::partnerNotEligible);
        if (!APPROVED.equals(partner.getStatus()) || !partner.isAvailable()) {
            throw partnerNotEligible();
        }
        Location location = partner.getCurrentLocation();
        LocalDateTime updatedAt = partner.getLocationUpdatedAt();
        if (location == null || location.getLatitude() == null || location.getLongitude() == null || updatedAt == null
                || updatedAt.isAfter(now) || updatedAt.isBefore(now.minusSeconds(partnerProperties.getLocationMaxAgeSeconds()))) {
            throw partnerNotEligible();
        }
        try {
            GeographicBoundingBox.aroundPartner(location.getLatitude().doubleValue(), location.getLongitude().doubleValue());
        } catch (IllegalArgumentException exception) {
            throw partnerNotEligible();
        }
        if (assignmentRepository.existsActiveAssignmentForPartnerUserId(userId)) {
            throw new ApiException(HttpStatus.CONFLICT, "DELIVERY_PARTNER_BUSY",
                    "The delivery partner already has an active assignment");
        }
        return partner;
    }

    private void validatePagination(int page, int size) {
        if (page < 0 || size < 1 || size > assignmentProperties.getPoolMaxPageSize()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Page must be nonnegative and size must be within the configured limit");
        }
    }

    private static Long principalUserId(AuthenticatedUser principal) {
        if (principal == null || principal.getUserId() == null || principal.getUserId() <= 0) {
            throw unauthenticated();
        }
        return principal.getUserId();
    }

    private static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
    }

    private static ApiException partnerNotEligible() {
        return new ApiException(HttpStatus.FORBIDDEN, "DELIVERY_PARTNER_NOT_ELIGIBLE",
                "The delivery partner is not eligible for open-pool discovery");
    }

    private static ApiException invalidCursor() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DISCOVERY_CURSOR",
                "A valid continuation token is required for this discovery page");
    }
}
