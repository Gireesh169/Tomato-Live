package com.tomatolive.modules.tracking.eta;

import java.util.Optional;

/**
 * Port interface for real road-network routing providers (e.g. OSRM, Google Routes, Mapbox).
 * Must return {@link Optional#empty()} when real routing data is unavailable — never invent ETAs.
 */
public interface RoutingProvider {

    Optional<RouteResult> computeRoute(double originLat, double originLon, double destLat, double destLon);
}
