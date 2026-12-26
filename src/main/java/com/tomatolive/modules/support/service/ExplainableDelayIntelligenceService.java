package com.tomatolive.modules.support.service;

import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.support.model.DelayCause;
import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.DelayEvidenceItem;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Wraps {@link DelayClassifier} with measured delay duration and actionable ops recommendations.
 */
@Service
public class ExplainableDelayIntelligenceService {

    public record DelayIntelligenceReport(
            DelayCause category,
            List<DelayEvidenceItem> evidence,
            long durationMinutes,
            double confidence,
            String suggestedAction,
            Instant evaluatedAt
    ) {
    }

    private final DelayClassifier delayClassifier;
    private final Clock clock;

    public ExplainableDelayIntelligenceService(DelayClassifier delayClassifier, Clock clock) {
        this.delayClassifier = delayClassifier;
        this.clock = clock;
    }

    public DelayIntelligenceReport analyze(
            SupportToolSnapshot.OrderStatusData status,
            SupportToolSnapshot.RestaurantPrepData prep,
            Optional<RiderAssignment> activeAssignment,
            SupportToolSnapshot.RiderLocationData riderLocation,
            EtaEstimate eta) {
        DelayClassificationResult base = delayClassifier.classify(status, prep, activeAssignment, riderLocation, eta);
        Instant now = clock.instant();

        long durationMinutes = switch (base.cause()) {
            case RESTAURANT_PREPARATION_DELAY -> prep.elapsedMinutes() != null
                    ? Math.max(0L, prep.elapsedMinutes() - prep.expectedPrepMinutes())
                    : 0L;
            case RIDER_ASSIGNMENT_DELAY -> status.readyAt() != null
                    ? Math.max(0L, Duration.between(
                            status.readyAt(),
                            activeAssignment.map(RiderAssignment::getAssignedAt).orElse(now)).toMinutes())
                    : 0L;
            case LOCATION_SIGNAL_LOSS -> riderLocation.ageSeconds() != null
                    ? riderLocation.ageSeconds() / 60L
                    : 0L;
            case ROUTE_CONGESTION -> eta != null && eta.durationSeconds() != null
                    ? Math.max(0L, eta.durationSeconds() / 60L)
                    : 0L;
            case RIDER_MOVEMENT_DELAY -> activeAssignment
                    .map(a -> Math.max(0L, Duration.between(
                            a.getPickedUpAt() != null ? a.getPickedUpAt() : a.getAssignedAt(), now).toMinutes()))
                    .orElse(0L);
            case UNKNOWN -> 0L;
        };

        String suggestedAction = switch (base.cause()) {
            case RESTAURANT_PREPARATION_DELAY -> "ESCALATE_TO_RESTAURANT_KITCHEN";
            case RIDER_ASSIGNMENT_DELAY -> "EXPAND_DISPATCH_RADIUS_AND_REOFFER";
            case LOCATION_SIGNAL_LOSS -> "CONTACT_RIDER_CHECK_CONNECTIVITY";
            case ROUTE_CONGESTION -> "NOTIFY_CUSTOMER_WITH_UPDATED_ETA_RANGE";
            case RIDER_MOVEMENT_DELAY -> "CHECK_RIDER_PROGRESS_OR_CONSIDER_REASSIGNMENT";
            case UNKNOWN -> "MONITOR_AND_GATHER_MORE_TELEMETRY";
        };

        return new DelayIntelligenceReport(
                base.cause(),
                base.evidence(),
                durationMinutes,
                base.confidence(),
                suggestedAction,
                base.evaluatedAt());
    }
}
