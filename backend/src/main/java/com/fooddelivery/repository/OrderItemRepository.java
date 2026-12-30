package com.fooddelivery.repository;

import com.fooddelivery.entity.OrderItem;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderItemRepository extends JpaRepository<OrderItem, Long> {
    @Query("select item from OrderItem item where item.order.id = :orderId order by item.id asc")
    List<OrderItem> findAllByOrderIdOrderByIdAsc(@Param("orderId") Long orderId);

    @Query("select item from OrderItem item where item.order.id in :orderIds "
            + "order by item.order.id asc, item.id asc")
    List<OrderItem> findAllByOrderIdsOrderByOrderIdAscIdAsc(@Param("orderIds") Collection<Long> orderIds);
}
