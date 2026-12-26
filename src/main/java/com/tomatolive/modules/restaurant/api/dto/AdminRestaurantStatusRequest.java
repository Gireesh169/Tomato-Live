package com.tomatolive.modules.restaurant.api.dto;

import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import jakarta.validation.constraints.NotNull;

public record AdminRestaurantStatusRequest(
        @NotNull RestaurantStatus status,
        Boolean acceptingOrders
) {
}
