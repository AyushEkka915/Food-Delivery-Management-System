package com.fooddelivery.dto.address;

public record CustomerAddressResponse(Long id, String label, String line1, String line2,
        String city, String pincode, boolean defaultAddress, Long locationId, String locationName,
        java.math.BigDecimal latitude, java.math.BigDecimal longitude) { }
