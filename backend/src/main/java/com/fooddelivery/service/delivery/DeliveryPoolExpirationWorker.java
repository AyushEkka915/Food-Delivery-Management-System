package com.fooddelivery.service.delivery;

import com.fooddelivery.entity.DeliveryOrderPool;
import com.fooddelivery.repository.DeliveryOrderPoolRepository;
import com.fooddelivery.repository.DeliveryOrderPoolRepository.ExpiredOpenPoolTarget;
import com.fooddelivery.repository.OrderRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Rechecks and expires one pool generation in its own transaction. */
@Service
public class DeliveryPoolExpirationWorker {
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final OrderRepository orderRepository;
    private final DeliveryOrderPoolRepository poolRepository;
    private final Clock clock;

    public DeliveryPoolExpirationWorker(OrderRepository orderRepository,
            DeliveryOrderPoolRepository poolRepository, Clock clock) {
        this.orderRepository = Objects.requireNonNull(orderRepository);
        this.poolRepository = Objects.requireNonNull(poolRepository);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExpirationResult expireIfStillEligible(ExpiredOpenPoolTarget target) {
        if (target == null || target.getPoolId() == null || target.getOrderId() == null) {
            throw new IllegalArgumentException("Expired pool target identifiers are required");
        }

        // All dispatch, cancellation, release, and claim mutations acquire the order before pool rows.
        if (orderRepository.findByIdForUpdate(target.getOrderId()).isEmpty()) {
            return ExpirationResult.ORDER_MISSING;
        }
        DeliveryOrderPool pool = poolRepository.findOpenByIdForUpdate(target.getPoolId()).orElse(null);
        if (pool == null || pool.getOrder() == null
                || !target.getOrderId().equals(pool.getOrder().getId())) {
            return ExpirationResult.POOL_CHANGED;
        }

        LocalDateTime decisionAt = LocalDateTime.ofInstant(clock.instant(), MARKET_ZONE);
        if (pool.getExpiresAt() == null || pool.getExpiresAt().isAfter(decisionAt)) {
            return ExpirationResult.NOT_EXPIRED;
        }

        pool.expire(decisionAt);
        poolRepository.flush();
        return ExpirationResult.EXPIRED;
    }

    public enum ExpirationResult {
        EXPIRED,
        ORDER_MISSING,
        POOL_CHANGED,
        NOT_EXPIRED
    }
}
