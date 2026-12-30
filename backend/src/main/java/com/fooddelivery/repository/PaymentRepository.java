package com.fooddelivery.repository;

import com.fooddelivery.entity.Payment;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    List<Payment> findAllByOrder_IdOrderByCreatedAtAscIdAsc(Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select payment from Payment payment where payment.order.id = :orderId order by payment.id asc")
    List<Payment> findPaymentsByOrderIdForUpdateOrderByIdAsc(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select payment from Payment payment where payment.order.id = :orderId "
            + "and payment.provider = 'COD' and payment.method = 'COD' order by payment.id asc")
    List<Payment> findCodPaymentsByOrderIdForUpdateOrderByIdAsc(@Param("orderId") Long orderId);

    @Query("select payment from Payment payment where payment.order.id in :orderIds "
            + "order by payment.order.id asc, payment.createdAt asc, payment.id asc")
    List<Payment> findAllByOrderIdsOrderByOrderIdCreatedAtIdAsc(@Param("orderIds") Collection<Long> orderIds);
}
