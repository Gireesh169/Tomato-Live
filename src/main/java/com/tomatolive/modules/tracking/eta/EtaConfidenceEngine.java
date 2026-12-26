package com.tomatolive.modules.tracking.eta;

import com.tomatolive.modules.tracking.config.TrackingProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Produces arrival estimates with explicit confidence intervals grounded ONLY in real
 * routing-provider results, actual restaurant preparation timestamps, and observed rider
 * movement history. Never invents traffic or route data.
 */
@Service
public class EtaConfidenceEngine {

    public record EtaConfidenceResult(
            String status,
            Instant estimatedArrivalAt,
            Instant earliestArrivalAt,
            Instant latestArrivalAt,
            Long routeDurationSeconds,
            Double distanceMeters,
            Long remainingPrepMinutes,
            Double observedAvgSpeedMps,
            String confidenceLevel,
            List<String> uncertaintyFactors,
            String provider,
            String reason
    ) {
        public static EtaConfidenceResult unavailable(String reason) {
            return new EtaConfidenceResult(
                    "UNAVAILABLE", null, null, null, null, null, null, null,
                    "UNAVAILABLE", List.of("routing_provider_unavailable"), null, reason);
        }
    }

    private final RoutingProvider routingProvider;
    private final JdbcTemplate jdbcTemplate;
    private final TrackingProperties.EtaProperties props;
    private final Clock clock;

    public EtaConfidenceEngine(
            RoutingProvider routingProvider,
            JdbcTemplate jdbcTemplate,
            TrackingProperties properties,
            Clock clock) {
        this.routingProvider = routingProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.props = properties.eta();
        this.clock = clock;
    }

    public EtaConfidenceResult compute(
            UUID riderId,
            double riderLat,
            double riderLon,
            double destLat,
            double destLon,
            int expectedPrepMinutes,
            Instant confirmedAt,
            Instant readyAt) {
        Optional<RouteResult> routeOpt = routingProvider.computeRoute(riderLat, riderLon, destLat, destLon);
        if (routeOpt.isEmpty()) {
            return EtaConfidenceResult.unavailable("Routing provider data unavailable");
        }

        Instant now = clock.instant();
        RouteResult route = routeOpt.get();
        List<String> factors = new ArrayList<>();

        long remainingPrepMinutes = 0L;
        if (readyAt == null && confirmedAt != null) {
            long elapsed = Math.max(0L, Duration.between(confirmedAt, now).toMinutes());
            remainingPrepMinutes = Math.max(0L, expectedPrepMinutes - elapsed);
            if (remainingPrepMinutes > 0) {
                factors.add("pending_restaurant_preparation");
            }
        }

        List<Double> recentSpeeds = riderId != null ? fetchRecentSpeeds(riderId) : List.of();
        Double avgSpeed = null;
        double lowerSpread = props.confidenceLowerRatio();
        double upperSpread = props.confidenceUpperRatio();
        String confidenceLevel;

        if (recentSpeeds.size() >= 3) {
            double mean = recentSpeeds.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            double variance = recentSpeeds.stream()
                    .mapToDouble(s -> (s - mean) * (s - mean))
                    .average().orElse(0.0);
            double stdDev = Math.sqrt(variance);
            double cv = mean > 0.1 ? stdDev / mean : 1.0;
            avgSpeed = Math.round(mean * 100.0) / 100.0;

            if (cv > 0.45) {
                upperSpread += 0.15;
                factors.add("high_rider_speed_variance");
                confidenceLevel = "LOW";
            } else if (cv > 0.25) {
                upperSpread += 0.05;
                factors.add("moderate_rider_speed_variance");
                confidenceLevel = "MEDIUM";
            } else {
                confidenceLevel = "HIGH";
            }
        } else {
            factors.add("limited_rider_movement_history");
            confidenceLevel = "MEDIUM";
        }

        if (route.durationSeconds() > 0 && route.distanceMeters() > 100.0) {
            double routeSpeed = route.distanceMeters() / route.durationSeconds();
            if (routeSpeed < 4.0) {
                upperSpread += 0.10;
                factors.add("slow_route_conditions");
                confidenceLevel = "LOW";
            }
        }

        long totalSeconds = Math.max(0L, route.durationSeconds() + remainingPrepMinutes * 60L);
        long earliestSeconds = Math.round(totalSeconds * (1.0 - Math.min(lowerSpread, 0.5)));
        long latestSeconds = Math.round(totalSeconds * (1.0 + upperSpread));

        return new EtaConfidenceResult(
                "AVAILABLE",
                now.plusSeconds(totalSeconds),
                now.plusSeconds(earliestSeconds),
                now.plusSeconds(latestSeconds),
                route.durationSeconds(),
                route.distanceMeters(),
                remainingPrepMinutes,
                avgSpeed,
                confidenceLevel,
                factors,
                route.provider(),
                null);
    }

    private List<Double> fetchRecentSpeeds(UUID riderId) {
        return jdbcTemplate.queryForList("""
                SELECT speed_mps FROM rider_location_history
                 WHERE rider_id = ?
                   AND speed_mps IS NOT NULL
                   AND recorded_at >= NOW() - INTERVAL '15 minutes'
                 ORDER BY recorded_at DESC
                 LIMIT 20
                """, Double.class, riderId);
    }
}
