package com.fooddelivery.dto.address;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;

public record CustomerAddressCreateRequest(
        @NotBlank @Size(max = 32) String label,
        @NotBlank @Size(max = 190) String line1,
        @Size(max = 190) String line2,
        @NotBlank @Size(max = 80) String city,
        @NotBlank @Size(max = 12) @Pattern(regexp = "[A-Za-z0-9 -]+") String pincode,
        @DecimalMin("-90.0") @DecimalMax("90.0") @Digits(integer = 3, fraction = 6) BigDecimal latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") @Digits(integer = 3, fraction = 6) BigDecimal longitude) {
    @AssertTrue(message = "Latitude and longitude must be supplied together")
    public boolean isCoordinatePairValid() { return (latitude == null) == (longitude == null); }
}
