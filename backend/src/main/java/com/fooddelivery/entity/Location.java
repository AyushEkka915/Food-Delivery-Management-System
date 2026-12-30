package com.fooddelivery.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name = "locations")
public class Location {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true, length = 120) private String name;
    @Column(precision = 9, scale = 6) private BigDecimal latitude;
    @Column(precision = 9, scale = 6) private BigDecimal longitude;
    protected Location() { }
    public static Location create(String name, BigDecimal latitude, BigDecimal longitude) {
        Location location = new Location();
        location.name = Objects.requireNonNull(name, "name is required");
        location.updateCoordinates(latitude, longitude);
        return location;
    }
    public static Location deliveryPartnerCurrent(String name, BigDecimal latitude, BigDecimal longitude) {
        Location location = new Location();
        location.name = Objects.requireNonNull(name, "name is required");
        location.updateCoordinates(latitude, longitude);
        return location;
    }
    public void updateCoordinates(BigDecimal latitude, BigDecimal longitude) {
        Objects.requireNonNull(latitude, "latitude is required");
        Objects.requireNonNull(longitude, "longitude is required");
        if (latitude.compareTo(new BigDecimal("-90")) < 0 || latitude.compareTo(new BigDecimal("90")) > 0
                || longitude.compareTo(new BigDecimal("-180")) < 0 || longitude.compareTo(new BigDecimal("180")) > 0) {
            throw new IllegalArgumentException("Coordinates are outside the supported range");
        }
        this.latitude = latitude;
        this.longitude = longitude;
    }
    public Long getId() { return id; }
    public String getName() { return name; }
    public BigDecimal getLatitude() { return latitude; }
    public BigDecimal getLongitude() { return longitude; }
}
