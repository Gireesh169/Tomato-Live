package com.tomatolive.modules.rider.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.rider.api.dto.RiderLocationUpdateRequest;
import com.tomatolive.modules.rider.api.dto.RiderLocationUpdateResponse;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.rider.location.LocationPingRecord;
import com.tomatolive.modules.rider.location.NearbyRider;
import com.tomatolive.modules.rider.location.RiderLocationHistoryWriter;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.rider.repository.RiderRepository;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
public class RiderLocationService {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationService.class);

    private final RiderRepository riderRepository;
    private final RiderLocationStore locationStore;
    private final RiderLocationHistoryWriter historyWriter;
    private final JdbcTemplate jdbcTemplate;
    private final RiderLocationProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, CachedOwner> ownerCache = new ConcurrentHashMap<>();
    private final long ownerCacheTtlMs = TimeUnit.MINUTES.toMillis(5);

    private final Timer ingestionLatencyTimer;
    private final Counter acceptedCounter;
    private final Counter staleSequenceCounter;
    private final Counter outOfOrderCounter;
    private final Counter redisErrorCounter;

    public RiderLocationService(
            RiderRepository riderRepository,
            RiderLocationStore locationStore,
            RiderLocationHistoryWriter historyWriter,
            JdbcTemplate jdbcTemplate,
            RiderLocationProperties properties,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            MeterRegistry meterRegistry) {
        this.riderRepository = riderRepository;
        this.locationStore = locationStore;
        this.historyWriter = historyWriter;
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.ingestionLatencyTimer = Timer.builder("tomato.rider.location.ingestion.latency")
                .description("End-to-end rider location ingestion latency")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(meterRegistry);
        this.acceptedCounter = Counter.builder("tomato.rider.location.ingested")
                .tag("outcome", "accepted")
                .register(meterRegistry);
        this.staleSequenceCounter = Counter.builder("tomato.rider.location.ingested")
                .tag("outcome", "stale_sequence")
                .register(meterRegistry);
        this.outOfOrderCounter = Counter.builder("tomato.rider.location.ingested")
                .tag("outcome", "out_of_order")
                .register(meterRegistry);
        this.redisErrorCounter = Counter.builder("tomato.rider.location.ingested")
                .tag("outcome", "redis_error")
                .register(meterRegistry);
    }

    public RiderLocationUpdateResponse ingestLocation(
            UUID riderId,
            RiderLocationUpdateRequest request,
            AuthenticatedUser principal) {
        long startNanos = System.nanoTime();
        try {
            verifyRiderOwnership(riderId, principal);
            validateCoordinatesAndTimestamp(request);

            Instant now = clock.instant();
            RiderLocationStore.IngestOutcome outcome;
            try {
                outcome = locationStore.recordLocationAtomic(
                        riderId,
                        request.latitude(),
                        request.longitude(),
                        request.sequenceNumber(),
                        request.timestamp(),
                        now,
                        request.accuracyMeters(),
                        request.speedMps(),
                        request.headingDegrees());
            } catch (DataAccessException ex) {
                redisErrorCounter.increment();
                log.warn("Redis unavailable during location update for riderId={}", riderId, ex);
                throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.LOCATION_STORE_UNAVAILABLE,
                        "Live location store is temporarily unavailable", ex);
            }

            if (outcome == RiderLocationStore.IngestOutcome.STALE_SEQUENCE) {
                staleSequenceCounter.increment();
                throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.STALE_LOCATION_SEQUENCE,
                        "Location update sequence number is stale");
            }
            if (outcome == RiderLocationStore.IngestOutcome.OUT_OF_ORDER_TIMESTAMP) {
                outOfOrderCounter.increment();
                throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.OUT_OF_ORDER_LOCATION,
                        "Location update timestamp is older than the latest recorded ping");
            }

            // Keep PostgreSQL eligibility heartbeat fresh as GPS pings arrive.
            // DispatchEligibilityService filters on rider_availability.last_heartbeat_at;
            // updating Redis alone would leave an ONLINE rider invisible after 60 seconds.
            int heartbeatRows = jdbcTemplate.update("""
                    UPDATE rider_availability
                       SET last_heartbeat_at = ?,
                           updated_at = ?
                     WHERE rider_id = ?
                       AND status IN ('ONLINE', 'BUSY')
                    """, java.sql.Timestamp.from(now), java.sql.Timestamp.from(now), riderId);

            if (heartbeatRows == 0) {
                // Do not leave an OFFLINE rider in Redis GEO after a late/in-flight browser ping.
                try {
                    locationStore.removeRider(riderId);
                } catch (DataAccessException cleanupError) {
                    log.warn("Could not remove offline rider {} from Redis after rejected GPS ping", riderId,
                            cleanupError);
                }
                throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.INVALID_ORDER_TRANSITION,
                        "Rider is OFFLINE. Switch to ONLINE before sharing GPS location.");
            }

            // Location history remains asynchronously batched; only the small heartbeat row is updated synchronously.
            boolean queued = historyWriter.enqueue(new LocationPingRecord(
                    UUID.randomUUID(),
                    riderId,
                    request.latitude(),
                    request.longitude(),
                    request.accuracyMeters(),
                    request.speedMps(),
                    request.headingDegrees(),
                    request.timestamp(),
                    now));

            acceptedCounter.increment();
            eventPublisher.publishEvent(new TrackingDomainEvents.RiderLocationEvent(
                    riderId, request.latitude(), request.longitude(), request.timestamp()));
            return new RiderLocationUpdateResponse(
                    riderId,
                    "ONLINE",
                    request.sequenceNumber(),
                    request.timestamp(),
                    now,
                    queued);
        } finally {
            ingestionLatencyTimer.record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
        }
    }

    public List<NearbyRider> findNearbyOnlineRiders(
            double latitude, double longitude, Double requestedRadiusMeters, int limit) {
        if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0
                || !Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Latitude must be in [-90, 90] and longitude must be in [-180, 180]");
        }
        double radius = requestedRadiusMeters != null
                ? Math.min(Math.max(10.0, requestedRadiusMeters), properties.maxSearchRadiusMeters())
                : properties.defaultSearchRadiusMeters();
        int boundedLimit = Math.min(Math.max(1, limit), 100);
        Instant minHeartbeat = clock.instant().minus(properties.heartbeatTimeout());

        try {
            return locationStore.findNearbyOnlineRiders(latitude, longitude, radius, boundedLimit, minHeartbeat);
        } catch (DataAccessException ex) {
            redisErrorCounter.increment();
            throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.LOCATION_STORE_UNAVAILABLE,
                    "Live location store is temporarily unavailable", ex);
        }
    }

    private void verifyRiderOwnership(UUID riderId, AuthenticatedUser principal) {
        if (principal == null || principal.role() != UserRole.RIDER) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Only the authenticated rider may update their own location");
        }
        UUID ownerUserId = resolveOwnerUserId(riderId);
        if (!principal.id().equals(ownerUserId)) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot update another rider's location");
        }
    }

    private UUID resolveOwnerUserId(UUID riderId) {
        long nowMs = clock.instant().toEpochMilli();
        CachedOwner cached = ownerCache.get(riderId);
        if (cached != null && cached.expiresAtMs() > nowMs) {
            return cached.userId();
        }
        UUID userId = riderRepository.findOwnerUserIdByRiderId(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));
        ownerCache.put(riderId, new CachedOwner(userId, nowMs + ownerCacheTtlMs));
        return userId;
    }

    private void validateCoordinatesAndTimestamp(RiderLocationUpdateRequest request) {
        double lat = request.latitude();
        double lon = request.longitude();
        if (!Double.isFinite(lat) || lat < -90.0 || lat > 90.0
                || !Double.isFinite(lon) || lon < -180.0 || lon > 180.0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Coordinates must be finite with latitude in [-90, 90] and longitude in [-180, 180]");
        }

        Instant now = clock.instant();
        Instant earliestAllowed = now.minus(properties.heartbeatTimeout());
        Instant latestAllowed = now.plus(properties.maxFutureClockSkew());
        if (request.timestamp().isBefore(earliestAllowed) || request.timestamp().isAfter(latestAllowed)) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.LOCATION_TIMESTAMP_INVALID,
                    "Location timestamp is outside the accepted freshness window");
        }
    }

    private record CachedOwner(UUID userId, long expiresAtMs) {
    }
}
