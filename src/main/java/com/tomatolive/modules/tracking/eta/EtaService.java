package com.tomatolive.modules.tracking.eta;

import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class EtaService {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;

    private final RoutingProvider routingProvider;
    private final TrackingProperties.EtaProperties etaProps;
    private final Clock clock;
    private final ConcurrentHashMap<String, CachedRoute> routeCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, OrderEtaState> orderEtaStates = new ConcurrentHashMap<>();

    public EtaService(RoutingProvider routingProvider, TrackingProperties properties, Clock clock) {
        this.routingProvider = routingProvider;
        this.etaProps = properties.eta();
        this.clock = clock;
    }

    public EtaEstimate estimateEta(UUID orderId, double riderLat, double riderLon, double destLat, double destLon) {
        Instant now = clock.instant();
        OrderEtaState lastState = orderEtaStates.get(orderId);
        if (lastState != null
                && lastState.expiresAt().isAfter(now)
                && haversineMeters(lastState.lat(), lastState.lon(), riderLat, riderLon)
                < etaProps.minRecalcDistanceMeters()) {
            return lastState.estimate();
        }

        String cacheKey = gridKey(riderLat, riderLon, destLat, destLon);
        CachedRoute cached = routeCache.get(cacheKey);
        RouteResult route;
        if (cached != null && cached.expiresAt().isAfter(now)) {
            route = cached.result();
        } else {
            Optional<RouteResult> fetched = routingProvider.computeRoute(riderLat, riderLon, destLat, destLon);
            if (fetched.isEmpty()) {
                EtaEstimate unavailable = EtaEstimate.unavailable("Routing provider data unavailable");
                orderEtaStates.put(orderId, new OrderEtaState(riderLat, riderLon, unavailable, now.plusSeconds(15)));
                return unavailable;
            }
            route = fetched.get();
            routeCache.put(cacheKey, new CachedRoute(route, now.plus(etaProps.cacheTtl())));
        }

        long duration = Math.max(0L, route.durationSeconds());
        long earliestSeconds = Math.round(duration * (1.0 - etaProps.confidenceLowerRatio()));
        long latestSeconds = Math.round(duration * (1.0 + etaProps.confidenceUpperRatio()));

        EtaEstimate estimate = EtaEstimate.available(
                now.plusSeconds(duration),
                now.plusSeconds(earliestSeconds),
                now.plusSeconds(latestSeconds),
                duration,
                route.distanceMeters(),
                route.provider());

        orderEtaStates.put(orderId, new OrderEtaState(riderLat, riderLon, estimate, now.plus(etaProps.cacheTtl())));
        return estimate;
    }

    public void evictOrder(UUID orderId) {
        orderEtaStates.remove(orderId);
    }

    private static String gridKey(double lat1, double lon1, double lat2, double lon2) {
        // Round to ~110m grid cells for safe route cache reuse.
        return String.format(Locale.ROOT, "%.3f,%.3f->%.3f,%.3f", lat1, lon1, lat2, lon2);
    }

    /**
     * Used strictly to decide whether a rider moved far enough to justify calling the real routing provider.
     */
    static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    private record CachedRoute(RouteResult result, Instant expiresAt) {
    }

    private record OrderEtaState(double lat, double lon, EtaEstimate estimate, Instant expiresAt) {
    }
}
