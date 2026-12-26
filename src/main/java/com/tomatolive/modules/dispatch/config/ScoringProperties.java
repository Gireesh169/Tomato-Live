package com.tomatolive.modules.dispatch.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.dispatch.scoring")
public record ScoringProperties(
        @DecimalMin("0.0") @DecimalMax("1.0") double roadEtaWeight,
        @DecimalMin("0.0") @DecimalMax("1.0") double distanceWeight,
        @DecimalMin("0.0") @DecimalMax("1.0") double capacityUtilizationWeight,
        @DecimalMin("0.0") @DecimalMax("1.0") double reliabilityWeight,
        @DecimalMin("0.0") @DecimalMax("1.0") double workloadWeight,
        @Min(60) long maxEtaSeconds,
        @DecimalMin("100.0") double maxDistanceMeters
) {
}
