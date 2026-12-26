package com.tomatolive.modules.support.model;

import com.tomatolive.modules.tracking.model.EtaEstimate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SupportToolSnapshot(
        OrderStatusData orderStatus,
        RiderLocationData riderLocation,
        EtaEstimate eta,
        List<TimelineEntry> timeline,
        RestaurantPrepData restaurantPreparation,
        DelayClassificationResult delayEvidence
) {
    public record OrderStatusData(
            UUID orderId,
            String orderNumber,
            String status,
            Instant placedAt,
            Instant confirmedAt,
            Instant readyAt,
            Instant deliveredAt,
            Instant cancelledAt
    ) {
    }

    public record RiderLocationData(
            boolean available,
            UUID riderId,
            Double latitude,
            Double longitude,
            Instant recordedAt,
            Long ageSeconds,
            boolean signalLost,
            String reason
    ) {
    }

    public record TimelineEntry(
            String eventType,
            String fromStatus,
            String toStatus,
            Instant occurredAt,
            String reason
    ) {
    }

    public record RestaurantPrepData(
            UUID restaurantId,
            String restaurantName,
            int expectedPrepMinutes,
            Instant confirmedAt,
            Instant readyAt,
            Long elapsedMinutes,
            boolean prepExceeded
    ) {
    }
}
