package com.fooddelivery.repository;

import com.fooddelivery.entity.Location;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LocationRepository extends JpaRepository<Location, Long> {
    java.util.Optional<Location> findByName(String name);
}
