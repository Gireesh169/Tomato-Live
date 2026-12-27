package com.tomatolive.modules.dispatch.service;

import com.tomatolive.modules.rider.location.NearbyRider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Filters Redis GEO candidates against PostgreSQL source-of-truth eligibility
 * (ACTIVE onboarding, ONLINE availability, fresh heartbeat, remaining capacity, not exhausted)
 * and ranks eligible riders by dispatch score (lower score = better candidate).
 */
@Service
public class RiderEligibilityService {

    private static final Logger log = LoggerFactory.getLogger(RiderEligibilityService.class);

    public record EligibleRiderCandidate(
            UUID riderId,
            double distanceMeters,
            short activeOrderCount,
            short maxConcurrentOrders,
            double dispatchScore
    ) {
    }

    private final JdbcTemplate jdbcTemplate;

    public RiderEligibilityService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<EligibleRiderCandidate> filterAndScore(
            List<NearbyRider> geoCandidates,
            Set<UUID> exhaustedRiderIds,
            Instant minHeartbeatAt) {
        if (geoCandidates.isEmpty()) {
            log.debug("dispatch_event=RIDER_ELIGIBILITY_CHECKED geoCandidateCount=0 exhaustedCount={} eligibleCount=0 minHeartbeatAt={}",
                    exhaustedRiderIds.size(), minHeartbeatAt);
            return List.of();
        }

        List<UUID> candidateIds = geoCandidates.stream()
                .map(NearbyRider::riderId)
                .filter(id -> !exhaustedRiderIds.contains(id))
                .toList();

        if (candidateIds.isEmpty()) {
            log.info("dispatch_event=RIDER_ELIGIBILITY_CHECKED geoCandidateCount={} nonExhaustedCount=0 exhaustedCount={} eligibleCount=0 minHeartbeatAt={}",
                    geoCandidates.size(), exhaustedRiderIds.size(), minHeartbeatAt);
            return List.of();
        }

        Map<UUID, Double> distanceByRider = new HashMap<>();
        for (NearbyRider c : geoCandidates) {
            distanceByRider.put(c.riderId(), c.distanceMeters());
        }

        String placeholders = String.join(",", candidateIds.stream().map(id -> "?").toList());
        String sql = """
                SELECT r.id, ra.active_order_count, r.max_concurrent_orders
                  FROM riders r
                  JOIN rider_availability ra ON ra.rider_id = r.id
                 WHERE r.id IN (%s)
                   AND r.onboarding_status = 'ACTIVE'
                   AND ra.status = 'ONLINE'
                   AND ra.last_heartbeat_at >= ?
                   AND ra.active_order_count < r.max_concurrent_orders
                """.formatted(placeholders);

        List<Object> params = new ArrayList<>(candidateIds.size() + 1);
        params.addAll(candidateIds);
        params.add(Timestamp.from(minHeartbeatAt));

        List<EligibleRiderCandidate> scored = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> {
                    UUID riderId = rs.getObject("id", UUID.class);
                    short active = rs.getShort("active_order_count");
                    short max = rs.getShort("max_concurrent_orders");
                    double distance = distanceByRider.getOrDefault(riderId, 0.0);
                    double score = calculateDispatchScore(distance, active, max);
                    return new EligibleRiderCandidate(riderId, distance, active, max, score);
                },
                params.toArray());

        scored.sort(Comparator.comparingDouble(EligibleRiderCandidate::dispatchScore));
        log.debug("dispatch_event=RIDER_ELIGIBILITY_CHECKED geoCandidateCount={} nonExhaustedCount={} eligibleCount={} minHeartbeatAt={}",
                geoCandidates.size(), candidateIds.size(), scored.size(), minHeartbeatAt);
        return scored;
    }

    /**
     * Lower score is better: distance (km) weighted heavily + fairness penalty for current load ratio.
     */
    public static double calculateDispatchScore(double distanceMeters, int activeOrderCount, int maxConcurrentOrders) {
        double distanceKm = Math.max(0.0, distanceMeters) / 1000.0;
        double loadRatio = maxConcurrentOrders > 0 ? ((double) activeOrderCount) / maxConcurrentOrders : 1.0;
        return distanceKm * 1.0 + loadRatio * 2.5;
    }
}
