package com.tomatolive.modules.rider.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.rider-location")
public record RiderLocationProperties(
        @NotNull Duration heartbeatTimeout,
        @NotNull Duration maxFutureClockSkew,
        @Min(1000) long cleanupIntervalMs,
        @DecimalMin("10.0") double defaultSearchRadiusMeters,
        @DecimalMin("100.0") double maxSearchRadiusMeters,
        @NotNull @Valid BatchProperties batch
) {
    public record BatchProperties(
            @Min(100) int queueCapacity,
            @Min(1) int batchSize,
            @Min(100) long flushIntervalMs
    ) {
    }
}
