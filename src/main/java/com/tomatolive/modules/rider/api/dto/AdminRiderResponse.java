package com.tomatolive.modules.rider.api.dto;

import com.tomatolive.modules.rider.domain.Rider;
import java.time.Instant;
import java.util.UUID;

public record AdminRiderResponse(
        UUID riderId, UUID userId, String email, String fullName, String phone,
        String vehicleType, String vehiclePlate, String onboardingStatus,
        short maxConcurrentOrders, Instant createdAt
) {
    public static AdminRiderResponse from(Rider rider) {
        return new AdminRiderResponse(rider.getId(), rider.getUser().getId(),
                rider.getUser().getEmail(), rider.getUser().getFullName(), rider.getPhone(),
                rider.getVehicleType().name(), rider.getVehiclePlate(),
                rider.getOnboardingStatus().name(), rider.getMaxConcurrentOrders(), rider.getCreatedAt());
    }
}