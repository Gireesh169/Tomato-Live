package com.tomatolive.modules.maps.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.maps.config.MapProviderProperties;
import com.tomatolive.modules.maps.model.GeocodingSuggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * OpenStreetMap Nominatim geocoding adapter for local development and low-volume usage.
 *
 * <p>Production note: The public Nominatim endpoint enforces strict rate limits (1 req/sec)
 * and is NOT suitable for high-volume commercial traffic. Set {@code GEOCODING_PROVIDER=disabled}
 * or swap in a commercial adapter / self-hosted Nominatim instance via {@code GEOCODING_BASE_URL}.
 */
@Component
public class NominatimGeocodingProvider implements GeocodingProvider {

    private static final Logger log = LoggerFactory.getLogger(NominatimGeocodingProvider.class);
    private static final String ERROR_CODE = "GEOCODING_UNAVAILABLE";

    private final MapProviderProperties properties;
    private final RestClient restClient;

    public NominatimGeocodingProvider(MapProviderProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.timeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.timeoutMs()));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.USER_AGENT, properties.geocodingUserAgent())
                .defaultHeader(HttpHeaders.ACCEPT, "application/json")
                .build();
    }

    @Override
    public String providerName() {
        return properties.geocodingProvider();
    }

    @Override
    public List<GeocodingSuggestion> search(String query, String countryCode, int limit) {
        if (isDisabled()) {
            throw unavailable("Geocoding provider is disabled");
        }
        String effectiveCountry = (countryCode == null || countryCode.isBlank())
                ? properties.defaultCountryCode()
                : countryCode.trim().toLowerCase(Locale.ROOT);
        int cappedLimit = Math.min(Math.max(limit, 1), 8);

        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(stripTrailingSlash(properties.geocodingBaseUrl()))
                .path("/search")
                .queryParam("q", query.trim())
                .queryParam("format", "jsonv2")
                .queryParam("addressdetails", 1)
                .queryParam("limit", cappedLimit)
                .queryParam("countrycodes", effectiveCountry);
        if (hasApiKey()) {
            builder.queryParam("key", properties.geocodingApiKey());
        }

        try {
            JsonNode root = restClient.get()
                    .uri(builder.build().encode().toUri())
                    .retrieve()
                    .body(JsonNode.class);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            List<GeocodingSuggestion> results = new ArrayList<>();
            for (JsonNode node : root) {
                parseNode(node).ifPresent(results::add);
            }
            return results;
        } catch (RestClientException ex) {
            log.warn("Geocoding search failed provider={} errorType={}", providerName(), ex.getClass().getSimpleName());
            throw unavailable("Address search is temporarily unavailable. Move the map pin or enter address manually.");
        }
    }

    @Override
    public Optional<GeocodingSuggestion> reverse(double latitude, double longitude) {
        if (isDisabled()) {
            throw unavailable("Geocoding provider is disabled");
        }
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(stripTrailingSlash(properties.geocodingBaseUrl()))
                .path("/reverse")
                .queryParam("lat", roundCoord(latitude))
                .queryParam("lon", roundCoord(longitude))
                .queryParam("format", "jsonv2")
                .queryParam("addressdetails", 1);
        if (hasApiKey()) {
            builder.queryParam("key", properties.geocodingApiKey());
        }

        try {
            JsonNode node = restClient.get()
                    .uri(builder.build().encode().toUri())
                    .retrieve()
                    .body(JsonNode.class);
            if (node == null || node.has("error")) {
                return Optional.empty();
            }
            return parseNode(node);
        } catch (RestClientException ex) {
            log.warn("Reverse geocoding failed provider={} errorType={}", providerName(), ex.getClass().getSimpleName());
            throw unavailable("Could not resolve street address automatically. You can type your address manually.");
        }
    }

    private Optional<GeocodingSuggestion> parseNode(JsonNode node) {
        String latText = node.path("lat").asText(null);
        String lonText = node.path("lon").asText(null);
        if (latText == null || lonText == null) {
            return Optional.empty();
        }
        double lat;
        double lon;
        try {
            lat = roundCoord(Double.parseDouble(latText));
            lon = roundCoord(Double.parseDouble(lonText));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) {
            return Optional.empty();
        }

        String displayName = node.path("display_name").asText("");
        JsonNode addr = node.path("address");
        String houseNumber = addr.path("house_number").asText("");
        String road = firstNonBlank(addr, "road", "pedestrian", "residential", "suburb", "neighbourhood", "amenity");
        String addressLine = (!houseNumber.isBlank() && !road.isBlank())
                ? houseNumber + " " + road
                : (!road.isBlank() ? road : truncate(displayName, 255));
        String city = firstNonBlank(addr, "city", "town", "village", "municipality", "state_district", "county");
        String postalCode = addr.path("postcode").asText("");
        String countryCode = addr.path("country_code").asText("").toUpperCase(Locale.ROOT);

        return Optional.of(new GeocodingSuggestion(
                displayName,
                truncate(addressLine, 255),
                truncate(city, 100),
                truncate(postalCode, 32),
                countryCode,
                lat,
                lon,
                providerName()));
    }

    private boolean isDisabled() {
        return "disabled".equalsIgnoreCase(properties.geocodingProvider());
    }

    private boolean hasApiKey() {
        return properties.geocodingApiKey() != null && !properties.geocodingApiKey().isBlank();
    }

    private static AppException unavailable(String message) {
        return new AppException(HttpStatus.SERVICE_UNAVAILABLE, ERROR_CODE, message);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String firstNonBlank(JsonNode node, String... keys) {
        for (String key : keys) {
            String value = node.path(key).asText("");
            if (!value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    public static double roundCoord(double value) {
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).doubleValue();
    }
}
