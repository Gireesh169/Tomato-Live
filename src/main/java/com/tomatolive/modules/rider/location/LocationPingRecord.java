package com.tomatolive.modules.rider.location;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LocationPingRecord(
        UUID id,
        UUID riderId,
        double latitude,
        double longitude,
        BigDecimal accuracyMeters,
        BigDecimal speedMps,
        BigDecimal headingDegrees,
        Instant recordedAt,
        Instant ingestedAt
) {
}
