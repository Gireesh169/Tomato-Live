package com.tomatolive.modules.support.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.support")
public record SupportProperties(
        String aiServiceBaseUrl,
        @Min(200) long aiServiceTimeoutMs,
        @Min(1) int assignmentDelayThresholdMinutes,
        @Min(1) int transitDelayBufferMinutes,
        @Min(10) int locationStaleSeconds,
        @DecimalMin("0.1") double congestionSpeedThresholdMps
) {
}
