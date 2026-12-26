package com.tomatolive.modules.dispatch.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.dispatch")
public record DispatchProperties(
        @NotNull Duration offerTtl,
        @DecimalMin("100.0") double searchRadiusMeters,
        @Min(1) int maxCandidates,
        @Min(0) int maxRetries,
        @Min(100) long retryDelayMs,
        @Min(1) int workerConcurrency,
        @Min(250) long offerExpiryScanMs,
        @Min(1) int offerExpiryBatchSize,
        @NotNull @Valid OutboxProperties outbox
) {
    public record OutboxProperties(
            @Min(100) long pollIntervalMs,
            @Min(1) int batchSize,
            @Min(1) int maxAttempts,
            @Min(100) long baseBackoffMs
    ) {
    }
}
