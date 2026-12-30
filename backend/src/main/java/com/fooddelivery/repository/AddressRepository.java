package com.fooddelivery.repository;

import com.fooddelivery.entity.Address;
import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AddressRepository extends JpaRepository<Address, Long> {
    @EntityGraph(attributePaths = "location")
    @Query("select address from Address address where address.user.id = :userId "
            + "order by address.defaultAddress desc, address.id asc")
    List<Address> findAllForCustomer(@Param("userId") Long userId);
    @EntityGraph(attributePaths = "location")
    @Query("select address from Address address "
            + "where address.id = :addressId and address.user.id = :userId")
    Optional<Address> findByIdAndUser_Id(
            @Param("addressId") Long addressId, @Param("userId") Long userId);
}
