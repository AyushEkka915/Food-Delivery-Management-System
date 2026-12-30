package com.fooddelivery.repository;

import com.fooddelivery.entity.CartItem;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartRepository extends JpaRepository<CartItem, Long> {
    @EntityGraph(attributePaths = {"foodItem", "foodItem.restaurant"})
    List<CartItem> findAllByUser_IdOrderByAddedAtAscIdAsc(Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select cartItem from CartItem cartItem where cartItem.user.id = :userId order by cartItem.id asc")
    List<CartItem> findAllByUserIdForUpdateOrderByIdAsc(@Param("userId") Long userId);

    @Query("select distinct cartItem.foodItem.restaurant.id from CartItem cartItem "
            + "where cartItem.user.id = :userId")
    List<Long> findDistinctRestaurantIdsByUserId(@Param("userId") Long userId);

    Optional<CartItem> findByUser_IdAndFoodItem_Id(Long userId, Long foodItemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select cartItem from CartItem cartItem "
            + "where cartItem.user.id = :userId and cartItem.foodItem.id = :foodItemId")
    Optional<CartItem> findByUserIdAndFoodItemIdForUpdate(
            @Param("userId") Long userId, @Param("foodItemId") Long foodItemId);
}
