package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.dispatch.config.ScoringProperties;
import com.tomatolive.modules.dispatch.domain.DispatchDecision;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.repository.DispatchDecisionRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.tracking.eta.RouteResult;
import com.tomatolive.modules.tracking.eta.RoutingProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Explainable, configurable multi-factor rider scoring engine.
 * Higher composite score (0.0 .. 1.0) = better candidate. Never invents road ETA or reliability data.
 */
@Service
public class IntelligentRiderScoringService {

    public static final String ALGORITHM_VERSION = "weighted-v1";
    private static final double NEUTRAL_RELIABILITY_PRIOR = 0.5;

    public record CandidateInput(
            UUID riderId,
            double latitude,
            double longitude,
            double distanceMeters,
            int activeOrderCount,
            int maxConcurrentOrders,
            boolean available
    ) {
    }

    public record ScoredRider(
            UUID riderId,
            double totalScore,
            Double roadEtaSeconds,
            String roadEtaSource,
            double distanceMeters,
            double capacityUtilization,
            double reliabilityScore,
            double expectedWorkloadScore,
            Map<String, Double> componentScores,
            String explanation
    ) {
    }

    private final ScoringProperties weights;
    private final RoutingProvider routingProvider;
    private final JdbcTemplate jdbcTemplate;
    private final DispatchDecisionRepository decisionRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public IntelligentRiderScoringService(
            ScoringProperties weights,
            RoutingProvider routingProvider,
            JdbcTemplate jdbcTemplate,
            DispatchDecisionRepository decisionRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.weights = weights;
        this.routingProvider = routingProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.decisionRepository = decisionRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public List<ScoredRider> scoreAndRank(
            double restaurantLat,
            double restaurantLon,
            List<CandidateInput> candidates) {
        List<CandidateInput> eligible = candidates.stream()
                .filter(c -> c.available() && c.activeOrderCount() < c.maxConcurrentOrders())
                .toList();
        if (eligible.isEmpty()) {
            return List.of();
        }

        // Bulk load reliability scores in a single SQL query (eliminates N+1 per candidate).
        Map<UUID, Double> reliabilityByRider = fetchHistoricalReliabilityBatch(
                eligible.stream().map(CandidateInput::riderId).toList());

        List<ScoredRider> results = new ArrayList<>(eligible.size());
        for (CandidateInput c : eligible) {
            Optional<RouteResult> route = routingProvider.computeRoute(
                    c.latitude(), c.longitude(), restaurantLat, restaurantLon);

            double roadEtaComponent;
            Double roadEtaSeconds;
            String roadEtaSource;
            if (route.isPresent()) {
                roadEtaSeconds = (double) route.get().durationSeconds();
                roadEtaSource = route.get().provider();
                roadEtaComponent = clamp01(1.0 - (roadEtaSeconds / weights.maxEtaSeconds()));
            } else {
                // Explicitly unavailable — never invent travel duration; use neutral 0.5 with explicit marker.
                roadEtaSeconds = null;
                roadEtaSource = "unavailable";
                roadEtaComponent = NEUTRAL_RELIABILITY_PRIOR;
            }

            double distanceComponent = clamp01(1.0 - (Math.max(0.0, c.distanceMeters()) / weights.maxDistanceMeters()));
            double utilization = c.maxConcurrentOrders() > 0
                    ? (double) c.activeOrderCount() / c.maxConcurrentOrders()
                    : 1.0;
            double capacityComponent = clamp01(1.0 - utilization);
            double reliability = reliabilityByRider.getOrDefault(c.riderId(), NEUTRAL_RELIABILITY_PRIOR);
            double workloadComponent = clamp01(1.0 - Math.min(1.0, c.activeOrderCount() / 4.0));

            double weightedSum =
                    weights.roadEtaWeight() * roadEtaComponent
                            + weights.distanceWeight() * distanceComponent
                            + weights.capacityUtilizationWeight() * capacityComponent
                            + weights.reliabilityWeight() * reliability
                            + weights.workloadWeight() * workloadComponent;
            double totalWeight = weights.roadEtaWeight()
                    + weights.distanceWeight()
                    + weights.capacityUtilizationWeight()
                    + weights.reliabilityWeight()
                    + weights.workloadWeight();
            double normalizedTotal = totalWeight > 0 ? weightedSum / totalWeight : 0.0;

            Map<String, Double> components = new LinkedHashMap<>();
            components.put("roadEta", round3(roadEtaComponent));
            components.put("distance", round3(distanceComponent));
            components.put("capacity", round3(capacityComponent));
            components.put("reliability", round3(reliability));
            components.put("workload", round3(workloadComponent));

            String explanation = String.format(
                    "total=%.3f roadEta=%s(%s) dist=%.0fm util=%.2f reliability=%.2f workload=%d",
                    normalizedTotal,
                    roadEtaSeconds != null ? Math.round(roadEtaSeconds) + "s" : "unavailable",
                    roadEtaSource,
                    c.distanceMeters(),
                    utilization,
                    reliability,
                    c.activeOrderCount());

            results.add(new ScoredRider(
                    c.riderId(),
                    round3(normalizedTotal),
                    roadEtaSeconds,
                    roadEtaSource,
                    c.distanceMeters(),
                    round3(utilization),
                    round3(reliability),
                    round3(workloadComponent),
                    components,
                    explanation));
        }

        results.sort(Comparator.comparingDouble(ScoredRider::totalScore).reversed()
                .thenComparingDouble(ScoredRider::distanceMeters));
        return results;
    }

    public DispatchDecision persistDecision(
            Order order,
            Rider selectedRider,
            DispatchOffer offer,
            List<ScoredRider> rankedCandidates,
            String reason) {
        Map<String, Object> weightsMap = new LinkedHashMap<>();
        weightsMap.put("roadEtaWeight", weights.roadEtaWeight());
        weightsMap.put("distanceWeight", weights.distanceWeight());
        weightsMap.put("capacityUtilizationWeight", weights.capacityUtilizationWeight());
        weightsMap.put("reliabilityWeight", weights.reliabilityWeight());
        weightsMap.put("workloadWeight", weights.workloadWeight());
        weightsMap.put("maxEtaSeconds", weights.maxEtaSeconds());
        weightsMap.put("maxDistanceMeters", weights.maxDistanceMeters());

        DispatchDecision decision = DispatchDecision.record(
                order,
                selectedRider,
                offer,
                ALGORITHM_VERSION,
                toJson(weightsMap),
                toJson(rankedCandidates),
                reason,
                clock.instant());
        return decisionRepository.save(decision);
    }

    Map<UUID, Double> fetchHistoricalReliabilityBatch(List<UUID> riderIds) {
        if (riderIds == null || riderIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", riderIds.stream().map(id -> "?").toList());
        String sql = """
                SELECT rider_id,
                       SUM(CASE WHEN status = 'DELIVERED' THEN 1.0 ELSE 0.0 END) / COUNT(*) AS reliability
                  FROM rider_assignments
                 WHERE rider_id IN (%s)
                   AND status IN ('DELIVERED', 'CANCELLED', 'REASSIGNED')
                 GROUP BY rider_id
                """.formatted(placeholders);

        Map<UUID, Double> map = new HashMap<>(riderIds.size());
        jdbcTemplate.query(
                sql,
                rs -> {
                    UUID riderId = rs.getObject("rider_id", UUID.class);
                    double ratio = rs.getDouble("reliability");
                    map.put(riderId, clamp01(ratio));
                },
                riderIds.toArray());
        return map;
    }

    double fetchHistoricalReliability(UUID riderId) {
        Double ratio = jdbcTemplate.queryForObject("""
                SELECT CASE
                    WHEN COUNT(*) = 0 THEN NULL
                    ELSE SUM(CASE WHEN status = 'DELIVERED' THEN 1.0 ELSE 0.0 END) / COUNT(*)
                END
                  FROM rider_assignments
                 WHERE rider_id = ?
                   AND status IN ('DELIVERED', 'CANCELLED', 'REASSIGNED')
                """, Double.class, riderId);
        return ratio != null ? clamp01(ratio) : NEUTRAL_RELIABILITY_PRIOR;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
