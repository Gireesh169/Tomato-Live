package com.tomatolive.modules.restaurant.api.dto;

import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AdminRestaurantRequest(
        @NotBlank @Size(max = 200) String name,
        @Size(max = 120) String slug,
        @Size(max = 2000) String description,
        @Size(max = 32) String phone,
        @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 255) String addressLine,
        @NotBlank @Size(max = 100) String city,
        @NotBlank @Size(max = 32) String postalCode,
        @Pattern(regexp = "^[A-Z]{2}$", message = "countryCode must be a 2-letter uppercase ISO code")
        String countryCode,
        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude,
        @Size(max = 64) String timezone,
        @Min(1) @Max(240) Short prepTimeMinutes,
        RestaurantStatus status,
        Boolean acceptingOrders,
        UUID ownerUserId
) {
}
