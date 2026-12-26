package com.tomatolive.modules.tracking.eta;

public record RouteResult(
        double distanceMeters,
        long durationSeconds,
        String provider
) {
}
