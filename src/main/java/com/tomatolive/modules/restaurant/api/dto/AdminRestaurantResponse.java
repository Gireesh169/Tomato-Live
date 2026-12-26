package com.tomatolive.modules.restaurant.api.dto;

import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;

import java.time.Instant;
import java.util.UUID;

public record AdminRestaurantResponse(
        UUID id,
        UUID ownerUserId,
        String slug,
        String name,
        String description,
        String phone,
        String email,
        String addressLine,
        String city,
        String postalCode,
        String countryCode,
        double latitude,
        double longitude,
        String timezone,
        RestaurantStatus status,
        short prepTimeMinutes,
        boolean acceptingOrders,
        Instant createdAt,
        Instant updatedAt
) {
    public static AdminRestaurantResponse from(Restaurant r) {
        return new AdminRestaurantResponse(
                r.getId(),
                r.getOwnerUser().getId(),
                r.getSlug(),
                r.getName(),
                r.getDescription(),
                r.getPhone(),
                r.getEmail(),
                r.getAddressLine(),
                r.getCity(),
                r.getPostalCode(),
                r.getCountryCode() == null ? null : r.getCountryCode().trim(),
                r.getLatitude(),
                r.getLongitude(),
                r.getTimezone(),
                r.getStatus(),
                r.getPrepTimeMinutes(),
                r.isAcceptingOrders(),
                r.getCreatedAt(),
                r.getUpdatedAt()
        );
    }
}
