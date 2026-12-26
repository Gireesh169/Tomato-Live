package com.tomatolive.modules.restaurant.api.dto;

import com.tomatolive.modules.restaurant.domain.MenuItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MenuItemResponse(
        UUID id,
        UUID restaurantId,
        String name,
        String description,
        BigDecimal price,
        String currency,
        boolean available,
        Instant createdAt,
        Instant updatedAt
) {
    public static MenuItemResponse from(MenuItem m) {
        return new MenuItemResponse(
                m.getId(),
                m.getRestaurant().getId(),
                m.getName(),
                m.getDescription(),
                m.getPrice(),
                m.getCurrency() == null ? null : m.getCurrency().trim(),
                m.isAvailable(),
                m.getCreatedAt(),
                m.getUpdatedAt()
        );
    }
}
