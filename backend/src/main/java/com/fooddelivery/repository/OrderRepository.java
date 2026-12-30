package com.fooddelivery.repository;

import com.fooddelivery.entity.Order;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {
    Page<Order> findAllByCustomer_Id(Long customerId, Pageable pageable);

    Page<Order> findAllByRestaurant_Owner_Id(Long ownerId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select orderRecord from Order orderRecord where orderRecord.id = :orderId")
    Optional<Order> findByIdForUpdate(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select orderRecord from Order orderRecord "
            + "where orderRecord.id = :orderId and orderRecord.customer.id = :customerId")
    Optional<Order> findByIdAndCustomerIdForUpdate(
            @Param("orderId") Long orderId, @Param("customerId") Long customerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select orderRecord from Order orderRecord "
            + "where orderRecord.id = :orderId and orderRecord.restaurant.owner.id = :ownerId")
    Optional<Order> findByIdAndRestaurantOwnerIdForUpdate(
            @Param("orderId") Long orderId, @Param("ownerId") Long ownerId);

    @Query("select customerOrder from Order customerOrder "
            + "where customerOrder.id = :orderId and customerOrder.customer.id = :customerId")
    Optional<Order> findByIdAndCustomerId(
            @Param("orderId") Long orderId, @Param("customerId") Long customerId);

    @EntityGraph(attributePaths = {"restaurant.location"})
    @Query("select orderRecord from Order orderRecord "
            + "where orderRecord.id = :orderId and orderRecord.customer.id = :customerId")
    Optional<Order> findForDeliveryTrackingByIdAndCustomerId(
            @Param("orderId") Long orderId, @Param("customerId") Long customerId);
}
