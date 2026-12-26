package com.tomatolive.modules.support.service;

import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.support.config.SupportProperties;
import com.tomatolive.modules.support.model.DelayCause;
import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.DelayEvidenceItem;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Deterministic, evidence-grounded delay classifier.
 * Never invents reasons; returns {@link DelayCause#UNKNOWN} when evidence is insufficient.
 */
@Component
public class DelayClassifier {

    private final SupportProperties properties;
    private final Clock clock;

    public DelayClassifier(SupportProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public DelayClassificationResult classify(
            SupportToolSnapshot.OrderStatusData status,
            SupportToolSnapshot.RestaurantPrepData prep,
            Optional<RiderAssignment> activeAssignment,
            SupportToolSnapshot.RiderLocationData riderLocation,
            EtaEstimate eta) {
        Instant now = clock.instant();
        List<DelayEvidenceItem> evidence = new ArrayList<>();

        // 1. Restaurant preparation delay (still preparing past expected window, or finished late)
        if (prep.prepExceeded()) {
            Instant ts = prep.readyAt() != null ? prep.readyAt() : now;
            evidence.add(new DelayEvidenceItem(
                    "restaurant_preparation",
                    "Preparation elapsed " + prep.elapsedMinutes() + "m vs expected " + prep.expectedPrepMinutes() + "m",
                    ts));
            if (prep.confirmedAt() != null) {
                evidence.add(new DelayEvidenceItem(
                        "order_timestamps", "Order confirmed at " + prep.confirmedAt(), prep.confirmedAt()));
            }
            return new DelayClassificationResult(DelayCause.RESTAURANT_PREPARATION_DELAY, 0.90, evidence, now);
        }

        // 2. Rider assignment delay (ready for pickup past threshold without assignment, or slow assignment)
        if (status.readyAt() != null) {
            Instant assignReference = activeAssignment.map(RiderAssignment::getAssignedAt).orElse(now);
            long waitMinutes = Math.max(0L, Duration.between(status.readyAt(), assignReference).toMinutes());
            if (activeAssignment.isEmpty()
                    && OrderStatus.READY_FOR_PICKUP.name().equals(status.status())
                    && waitMinutes >= properties.assignmentDelayThresholdMinutes()) {
                evidence.add(new DelayEvidenceItem(
                        "rider_assignment",
                        "Order ready for " + waitMinutes + "m with no active rider assigned",
                        now));
                evidence.add(new DelayEvidenceItem(
                        "order_timestamps", "Order marked ready at " + status.readyAt(), status.readyAt()));
                return new DelayClassificationResult(DelayCause.RIDER_ASSIGNMENT_DELAY, 0.88, evidence, now);
            }
            if (activeAssignment.isPresent() && waitMinutes >= properties.assignmentDelayThresholdMinutes()) {
                evidence.add(new DelayEvidenceItem(
                        "rider_assignment",
                        "Rider assigned " + waitMinutes + "m after order became ready",
                        activeAssignment.get().getAssignedAt()));
                evidence.add(new DelayEvidenceItem(
                        "order_timestamps", "Order marked ready at " + status.readyAt(), status.readyAt()));
                return new DelayClassificationResult(DelayCause.RIDER_ASSIGNMENT_DELAY, 0.82, evidence, now);
            }
        }

        // 3. Location signal loss (assigned rider has missing or stale GPS heartbeat)
        if (activeAssignment.isPresent() && (!riderLocation.available() || riderLocation.signalLost())) {
            String obs = riderLocation.available()
                    ? "Last rider GPS ping was " + riderLocation.ageSeconds() + "s ago (stale threshold "
                    + properties.locationStaleSeconds() + "s)"
                    : "No live rider GPS location available";
            Instant ts = riderLocation.recordedAt() != null ? riderLocation.recordedAt() : now;
            evidence.add(new DelayEvidenceItem("rider_location", obs, ts));
            return new DelayClassificationResult(DelayCause.LOCATION_SIGNAL_LOSS, 0.85, evidence, now);
        }

        // 4. Route congestion (real routing data shows slow average road speed)
        if (activeAssignment.isPresent()
                && eta != null
                && "AVAILABLE".equals(eta.status())
                && eta.durationSeconds() != null
                && eta.durationSeconds() > 0
                && eta.distanceMeters() != null
                && eta.distanceMeters() > 100.0) {
            double avgSpeedMps = eta.distanceMeters() / eta.durationSeconds();
            if (avgSpeedMps < properties.congestionSpeedThresholdMps()) {
                evidence.add(new DelayEvidenceItem(
                        "routing_eta",
                        String.format("Routing provider reports %.0fm taking %ds (avg speed %.2f m/s < %.2f m/s threshold)",
                                eta.distanceMeters(), eta.durationSeconds(),
                                avgSpeedMps, properties.congestionSpeedThresholdMps()),
                        now));
                return new DelayClassificationResult(DelayCause.ROUTE_CONGESTION, 0.78, evidence, now);
            }
        }

        // 5. Rider movement delay (transit time since assignment/pickup exceeded expected duration + buffer)
        if (activeAssignment.isPresent() && eta != null && "AVAILABLE".equals(eta.status()) && eta.durationSeconds() != null) {
            RiderAssignment assignment = activeAssignment.get();
            Instant transitStart = assignment.getPickedUpAt() != null ? assignment.getPickedUpAt() : assignment.getAssignedAt();
            long elapsedSeconds = Math.max(0L, Duration.between(transitStart, now).toSeconds());
            long thresholdSeconds = eta.durationSeconds() + Duration.ofMinutes(properties.transitDelayBufferMinutes()).toSeconds();
            if (elapsedSeconds > thresholdSeconds) {
                evidence.add(new DelayEvidenceItem(
                        "rider_transit",
                        "Elapsed transit " + (elapsedSeconds / 60) + "m exceeded route ETA "
                                + (eta.durationSeconds() / 60) + "m plus buffer "
                                + properties.transitDelayBufferMinutes() + "m",
                        now));
                evidence.add(new DelayEvidenceItem(
                        "assignment_timestamps", "Transit started at " + transitStart, transitStart));
                return new DelayClassificationResult(DelayCause.RIDER_MOVEMENT_DELAY, 0.75, evidence, now);
            }
        }

        // 6. Insufficient evidence -> UNKNOWN (never fabricate a delay cause)
        evidence.add(new DelayEvidenceItem(
                "evidence_check",
                "Current order status is " + status.status() + "; no delay threshold breached or insufficient telemetry",
                now));
        return new DelayClassificationResult(DelayCause.UNKNOWN, 0.40, evidence, now);
    }
}
