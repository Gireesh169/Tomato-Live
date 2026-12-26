package com.tomatolive.modules.maps.service;

import com.tomatolive.modules.maps.model.GeocodingSuggestion;

import java.util.List;
import java.util.Optional;

/**
 * Vendor-agnostic geocoding abstraction so address search and reverse geocoding
 * can switch between OpenStreetMap Nominatim (local dev) and a commercial provider
 * (e.g., Google Maps, Mapbox, HERE, LocationIQ) without changing business logic.
 */
public interface GeocodingProvider {

    String providerName();

    List<GeocodingSuggestion> search(String query, String countryCode, int limit);

    Optional<GeocodingSuggestion> reverse(double latitude, double longitude);
}
