package com.tomatolive.modules.payment.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app.payments.webhook")
public record PaymentWebhookProperties(
        @NotBlank(message = "PAYMENT_WEBHOOK_SECRET must be configured")
        String secret,
        @NotBlank(message = "Payment provider name must be configured")
        String provider,
        @NotNull(message = "Webhook timestamp tolerance must be configured")
        Duration timestampTolerance,
        @Min(value = 1024, message = "Webhook maxBodyBytes must be at least 1024")
        int maxBodyBytes
) {
}
