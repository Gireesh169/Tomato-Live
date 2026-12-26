package com.tomatolive.modules.dispatch.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.dispatch.batching")
public record BatchingProperties(
        @DecimalMin("50.0") double maxPickupSeparationMeters,
        @DecimalMin("1.0") double maxDetourRatio,
        @Min(5) int maxWindowMinutes
) {
}
