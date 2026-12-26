package com.tomatolive.modules.tracking.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.tracking")
public record TrackingProperties(
        @Min(1000) long sseTimeoutMs,
        @Min(1000) long heartbeatIntervalMs,
        @Min(1) int replayBufferSize,
        @NotNull Duration replayTtl,
        @NotNull @Valid EtaProperties eta
) {
    public record EtaProperties(
            String routingBaseUrl,
            @Min(100) long routingTimeoutMs,
            @NotNull Duration cacheTtl,
            @DecimalMin("1.0") double minRecalcDistanceMeters,
            @DecimalMin("0.0") @DecimalMax("0.9") double confidenceLowerRatio,
            @DecimalMin("0.0") @DecimalMax("2.0") double confidenceUpperRatio
    ) {
    }
}
