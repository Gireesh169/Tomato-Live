package com.tomatolive.modules.tracking.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record TrackingEvent(
        String eventId,
        UUID orderId,
        TrackingEventType type,
        Instant occurredAt,
        Map<String, Object> data
) {
}
