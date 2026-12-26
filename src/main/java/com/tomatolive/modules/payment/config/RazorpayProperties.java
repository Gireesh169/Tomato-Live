package com.tomatolive.modules.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Razorpay gateway configuration. Key Secret and Webhook Secret MUST remain server-side only.
 */
@ConfigurationProperties(prefix = "app.payments.razorpay")
public record RazorpayProperties(
        String keyId,
        String keySecret,
        String webhookSecret,
        String mode,
        String apiBaseUrl,
        int connectTimeoutMs,
        int readTimeoutMs
) {
    public RazorpayProperties {
        if (mode == null || mode.isBlank()) {
            mode = "test";
        }
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            apiBaseUrl = "https://api.razorpay.com";
        }
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = 5000;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = 10000;
        }
    }

    public boolean isConfigured() {
        return keyId != null && !keyId.isBlank() && keySecret != null && !keySecret.isBlank();
    }

    public boolean isTestMode() {
        return "test".equalsIgnoreCase(mode) || (keyId != null && keyId.startsWith("rzp_test_"));
    }
}
