package com.fooddelivery.repository;

import com.fooddelivery.entity.CheckoutIdempotency;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CheckoutIdempotencyRepository extends JpaRepository<CheckoutIdempotency, Long> {
    @EntityGraph(attributePaths = "order")
    @Query("select record from CheckoutIdempotency record "
            + "where record.customer.id = :customerId and record.idempotencyKey = :idempotencyKey")
    Optional<CheckoutIdempotency> findByCustomerIdAndIdempotencyKey(
            @Param("customerId") Long customerId, @Param("idempotencyKey") String idempotencyKey);
}
