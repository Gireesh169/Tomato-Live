package com.tomatolive.modules.maps.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.maps")
public record MapProviderProperties(
        String geocodingProvider,
        String geocodingBaseUrl,
        String geocodingApiKey,
        String geocodingUserAgent,
        int timeoutMs,
        String defaultCountryCode
) {
    public MapProviderProperties {
        if (geocodingProvider == null || geocodingProvider.isBlank()) {
            geocodingProvider = "nominatim";
        }
        if (geocodingBaseUrl == null || geocodingBaseUrl.isBlank()) {
            geocodingBaseUrl = "https://nominatim.openstreetmap.org";
        }
        if (geocodingUserAgent == null || geocodingUserAgent.isBlank()) {
            geocodingUserAgent = "TomatoLiveLocalDev/0.1 (contact: dev@localhost)";
        }
        if (timeoutMs <= 0) {
            timeoutMs = 4000;
        }
        if (defaultCountryCode == null || defaultCountryCode.isBlank()) {
            defaultCountryCode = "in";
        }
    }
}
