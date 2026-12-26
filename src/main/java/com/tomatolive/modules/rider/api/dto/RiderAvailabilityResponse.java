package com.tomatolive.modules.rider.api.dto;

import com.tomatolive.modules.rider.domain.RiderAvailability;

import java.time.Instant;
import java.util.UUID;

public record RiderAvailabilityResponse(
        UUID riderId,
        String status,
        short activeOrderCount,
        short maxConcurrentOrders,
        Instant lastHeartbeatAt,
        Instant updatedAt
) {
    public static RiderAvailabilityResponse from(RiderAvailability ra, short maxConcurrentOrders) {
        return new RiderAvailabilityResponse(
                ra.getRider().getId(),
                ra.getStatus().name(),
                ra.getActiveOrderCount(),
                maxConcurrentOrders,
                ra.getLastHeartbeatAt(),
                ra.getUpdatedAt());
    }
}
