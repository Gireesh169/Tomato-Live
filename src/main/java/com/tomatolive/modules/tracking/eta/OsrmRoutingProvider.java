package com.tomatolive.modules.tracking.eta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Real OSRM HTTP routing provider adapter.
 * When {@code ROUTING_PROVIDER_BASE_URL} is unconfigured or unreachable, safely returns
 * {@link Optional#empty()} so callers report an explicit unavailable ETA instead of inventing one.
 */
@Component
public class OsrmRoutingProvider implements RoutingProvider {

    private static final Logger log = LoggerFactory.getLogger(OsrmRoutingProvider.class);

    private final String baseUrl;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OsrmRoutingProvider(TrackingProperties properties, ObjectMapper objectMapper) {
        String configured = properties.eta().routingBaseUrl();
        this.baseUrl = configured != null ? configured.trim().replaceAll("/+$", "") : "";
        this.timeout = Duration.ofMillis(properties.eta().routingTimeoutMs());
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
    }

    @Override
    public Optional<RouteResult> computeRoute(double originLat, double originLon, double destLat, double destLon) {
        if (baseUrl.isEmpty()) {
            return Optional.empty();
        }

        String url = String.format(Locale.ROOT,
                "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false",
                baseUrl, originLon, originLat, destLon, destLat);

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(timeout)
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Routing provider returned HTTP {} for route query", response.statusCode());
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            if (!"Ok".equalsIgnoreCase(root.path("code").asText())) {
                return Optional.empty();
            }
            JsonNode firstRoute = root.path("routes").path(0);
            if (firstRoute.isMissingNode() || !firstRoute.has("distance") || !firstRoute.has("duration")) {
                return Optional.empty();
            }
            double distanceMeters = firstRoute.get("distance").asDouble();
            long durationSeconds = Math.max(0L, Math.round(firstRoute.get("duration").asDouble()));
            return Optional.of(new RouteResult(distanceMeters, durationSeconds, "osrm"));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Failed to query routing provider for ETA calculation: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
