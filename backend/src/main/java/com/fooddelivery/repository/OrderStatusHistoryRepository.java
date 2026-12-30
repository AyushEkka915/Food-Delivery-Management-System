package com.fooddelivery.repository;

import com.fooddelivery.entity.OrderStatusHistory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, Long> {
    List<OrderStatusHistory> findAllByOrder_IdOrderByCreatedAtAscIdAsc(Long orderId);

    @Query("select history from OrderStatusHistory history "
            + "where history.order.id = :orderId and history.order.customer.id = :customerId "
            + "order by history.createdAt asc, history.id asc")
    List<OrderStatusHistory> findAllByOrderIdAndCustomerIdOrderByCreatedAtAscIdAsc(
            @Param("orderId") Long orderId, @Param("customerId") Long customerId);
}
