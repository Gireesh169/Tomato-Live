package com.tomatolive.modules.tracking.model;

import java.time.Instant;

public record EtaEstimate(
        String status,
        Instant estimatedArrivalAt,
        Instant earliestArrivalAt,
        Instant latestArrivalAt,
        Long durationSeconds,
        Double distanceMeters,
        String provider,
        String reason
) {
    public static EtaEstimate available(
            Instant estimatedArrivalAt,
            Instant earliestArrivalAt,
            Instant latestArrivalAt,
            long durationSeconds,
            double distanceMeters,
            String provider) {
        return new EtaEstimate(
                "AVAILABLE",
                estimatedArrivalAt,
                earliestArrivalAt,
                latestArrivalAt,
                durationSeconds,
                distanceMeters,
                provider,
                null);
    }

    public static EtaEstimate unavailable(String reason) {
        return new EtaEstimate(
                "UNAVAILABLE",
                null,
                null,
                null,
                null,
                null,
                null,
                reason);
    }
}
