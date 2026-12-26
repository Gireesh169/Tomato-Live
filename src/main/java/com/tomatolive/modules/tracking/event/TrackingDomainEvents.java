package com.tomatolive.modules.tracking.event;

import com.tomatolive.modules.order.domain.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public final class TrackingDomainEvents {

    private TrackingDomainEvents() {
    }

    public record OrderStatusChangedEvent(
            UUID orderId,
            UUID recipientUserId,
            OrderStatus status
    ) {
    }

    public record RiderAssignedEvent(
            UUID orderId,
            UUID recipientUserId,
            UUID riderId,
            UUID assignmentId,
            boolean reassigned
    ) {
    }

    public record RiderLocationEvent(
            UUID riderId,
            double latitude,
            double longitude,
            Instant recordedAt
    ) {
    }
}
