package com.tomatolive.modules.rider.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public record RiderLocationUpdateRequest(
        @NotNull(message = "latitude must not be null")
        @DecimalMin(value = "-90.0", message = "latitude must be >= -90.0")
        @DecimalMax(value = "90.0", message = "latitude must be <= 90.0")
        Double latitude,

        @NotNull(message = "longitude must not be null")
        @DecimalMin(value = "-180.0", message = "longitude must be >= -180.0")
        @DecimalMax(value = "180.0", message = "longitude must be <= 180.0")
        Double longitude,

        @NotNull(message = "timestamp must not be null")
        Instant timestamp,

        @NotNull(message = "sequenceNumber must not be null")
        @Min(value = 1, message = "sequenceNumber must be >= 1")
        Long sequenceNumber,

        @DecimalMin(value = "0.0", message = "accuracyMeters must be >= 0")
        @DecimalMax(value = "9999.99", message = "accuracyMeters must be <= 9999.99")
        BigDecimal accuracyMeters,

        @DecimalMin(value = "0.0", message = "speedMps must be >= 0")
        @DecimalMax(value = "9999.99", message = "speedMps must be <= 9999.99")
        BigDecimal speedMps,

        @DecimalMin(value = "0.0", message = "headingDegrees must be >= 0")
        @DecimalMax(value = "359.99", message = "headingDegrees must be < 360")
        BigDecimal headingDegrees
) {
}
