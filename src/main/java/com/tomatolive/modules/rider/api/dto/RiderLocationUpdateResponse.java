package com.tomatolive.modules.rider.api.dto;

import java.time.Instant;
import java.util.UUID;

public record RiderLocationUpdateResponse(
        UUID riderId,
        String status,
        long sequenceNumber,
        Instant recordedAt,
        Instant serverReceivedAt,
        boolean queuedForHistory
) {
}
