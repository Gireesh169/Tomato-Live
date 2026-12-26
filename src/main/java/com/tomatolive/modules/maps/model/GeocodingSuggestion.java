package com.tomatolive.modules.maps.model;

public record GeocodingSuggestion(
        String displayName,
        String addressLine,
        String city,
        String postalCode,
        String countryCode,
        double latitude,
        double longitude,
        String provider
) {
}
