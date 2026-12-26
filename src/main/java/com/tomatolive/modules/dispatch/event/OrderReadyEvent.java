package com.tomatolive.modules.dispatch.event;

import java.time.Instant;
import java.util.UUID;

public record OrderReadyEvent(
        UUID orderId,
        UUID restaurantId,
        int attempt,
        Instant occurredAt,
        String traceId
) {
}
