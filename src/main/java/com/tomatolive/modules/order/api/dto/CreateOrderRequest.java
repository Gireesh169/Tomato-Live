package com.tomatolive.modules.order.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record CreateOrderRequest(
        @NotNull(message = "must not be null")
        UUID restaurantId,

        @NotEmpty(message = "must contain at least one item")
        @Valid
        List<OrderItemRequest> items,

        @NotBlank(message = "must not be blank")
        @Size(max = 255)
        String deliveryAddressLine,

        @NotBlank(message = "must not be blank")
        @Size(max = 100)
        String deliveryCity,

        @NotBlank(message = "must not be blank")
        @Size(max = 32)
        String deliveryPostalCode,

        @NotNull(message = "must not be null")
        @DecimalMin(value = "-90.0", message = "must be >= -90.0")
        @DecimalMax(value = "90.0", message = "must be <= 90.0")
        Double deliveryLatitude,

        @NotNull(message = "must not be null")
        @DecimalMin(value = "-180.0", message = "must be >= -180.0")
        @DecimalMax(value = "180.0", message = "must be <= 180.0")
        Double deliveryLongitude,

        @Size(max = 500)
        String customerNotes
) {
    public record OrderItemRequest(
            @NotNull(message = "must not be null")
            UUID menuItemId,

            @Min(value = 1, message = "must be at least 1")
            @Max(value = 100, message = "must be at most 100")
            int quantity,

            @Size(max = 500)
            String specialInstructions
    ) {
    }
}
