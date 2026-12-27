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
import com.tomatolive.modules.rider.location.RiderOfflineCleanupScheduler;
import com.tomatolive.modules.rider.repository.RiderRepository;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.data.redis.RedisConnectionFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RiderLocationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

    @Mock
    private RiderRepository riderRepository;

    @Mock
    private JdbcTemplate jdbcTemplate;

    private RiderLocationProperties properties;
    private SimpleMeterRegistry meterRegistry;
    private AtomicInMemoryLocationStore store;
    private RiderLocationHistoryWriter historyWriter;
    private RiderLocationService service;
    private Clock clock;

    @BeforeEach
    void setUp() {
        properties = new RiderLocationProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(30),
                10000L,
                3000.0,
                25000.0,
                new RiderLocationProperties.BatchProperties(1000, 100, 2000L));
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        // Successful location ingestion must refresh an ONLINE/BUSY PostgreSQL heartbeat.
        lenient().when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);
        // The cleanup test marks one stale rider offline; other tests do not invoke this batch.
        lenient().when(jdbcTemplate.batchUpdate(anyString(), any(BatchPreparedStatementSetter.class)))
                .thenReturn(new int[]{1});
        meterRegistry = new SimpleMeterRegistry();
        store = new AtomicInMemoryLocationStore();
        historyWriter = new RiderLocationHistoryWriter(properties, jdbcTemplate, meterRegistry);
        service = new RiderLocationService(
                riderRepository, store, historyWriter, jdbcTemplate, properties,
                mock(org.springframework.context.ApplicationEventPublisher.class), clock, meterRegistry);
    }

    @Test
    void rejectsInvalidCoordinatesAndOutOfWindowTimestamps() {
        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = riderPrincipal(userId);
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));

        assertThatThrownBy(() -> service.ingestLocation(
                riderId, new RiderLocationUpdateRequest(91.0, 0.0, NOW, 1L, null, null, null), principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.VALIDATION_ERROR));

        assertThatThrownBy(() -> service.ingestLocation(
                riderId, new RiderLocationUpdateRequest(0.0, -181.0, NOW, 1L, null, null, null), principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.VALIDATION_ERROR));

        assertThatThrownBy(() -> service.ingestLocation(
                riderId, new RiderLocationUpdateRequest(30.2672, -97.7431, NOW.minusSeconds(61), 1L, null, null, null), principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.LOCATION_TIMESTAMP_INVALID));

        assertThatThrownBy(() -> service.ingestLocation(
                riderId, new RiderLocationUpdateRequest(30.2672, -97.7431, NOW.plusSeconds(31), 1L, null, null, null), principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.LOCATION_TIMESTAMP_INVALID));
    }

    @Test
    void rejectsUnauthorizedRiderAndNonRiderRole() {
        UUID riderId = UUID.randomUUID();
        UUID ownerUserId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(ownerUserId));

        assertThatThrownBy(() -> service.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2672, -97.7431, NOW, 1L, null, null, null),
                riderPrincipal(otherUserId)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED);
                });

        AuthenticatedUser customer = new AuthenticatedUser(ownerUserId, "c@test.local", "hash", UserRole.CUSTOMER, true);
        assertThatThrownBy(() -> service.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2672, -97.7431, NOW, 1L, null, null, null),
                customer))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void rejectsStaleSequenceAndOutOfOrderTimestamps() {
        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = riderPrincipal(userId);
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));

        RiderLocationUpdateResponse first = service.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2672, -97.7431, NOW.minusSeconds(5), 10L, null, null, null),
                principal);
        assertThat(first.status()).isEqualTo("ONLINE");

        // Equal or lower sequence number rejected
        assertThatThrownBy(() -> service.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2675, -97.7435, NOW.minusSeconds(2), 10L, null, null, null),
                principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.STALE_LOCATION_SEQUENCE);
                });

        // Higher sequence number with older timestamp rejected
        assertThatThrownBy(() -> service.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2675, -97.7435, NOW.minusSeconds(10), 11L, null, null, null),
                principal))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.OUT_OF_ORDER_LOCATION);
                });
    }

    @Test
    void buffersHistoryAsynchronouslyWithZeroSynchronousDbWrites() {
        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = riderPrincipal(userId);
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));

        for (long seq = 1; seq <= 5; seq++) {
            service.ingestLocation(
                    riderId,
                    new RiderLocationUpdateRequest(30.2672, -97.7431, NOW.minusSeconds(10 - seq), seq,
                            BigDecimal.valueOf(5.0), BigDecimal.valueOf(7.2), BigDecimal.valueOf(90.0)),
                    principal);
        }

        // Location history is still batched; only the rider heartbeat row is touched synchronously.
        verify(jdbcTemplate, never()).batchUpdate(anyString(), any(BatchPreparedStatementSetter.class));
        assertThat(historyWriter.pendingCount()).isEqualTo(5);

        int flushed = historyWriter.flushBatch();
        assertThat(flushed).isEqualTo(5);
        assertThat(historyWriter.pendingCount()).isZero();
        assertThat(meterRegistry.get("tomato.rider.location.history.flushed").counter().count()).isEqualTo(5.0);
        verify(jdbcTemplate).batchUpdate(anyString(), any(Collection.class), anyInt(),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @Test
    void rejectsGpsWhenRiderIsOfflineInsteadOfReportingFalseAcceptance() {
        RiderLocationStore offlineStore = mock(RiderLocationStore.class);
        when(offlineStore.recordLocationAtomic(any(), any(Double.class), any(Double.class), any(Long.class),
                any(), any(), any(), any(), any()))
                .thenReturn(RiderLocationStore.IngestOutcome.ACCEPTED);
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(0);

        RiderLocationService offlineService = new RiderLocationService(
                riderRepository, offlineStore, historyWriter, jdbcTemplate, properties,
                mock(org.springframework.context.ApplicationEventPublisher.class), clock, meterRegistry);

        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));

        assertThatThrownBy(() -> offlineService.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(16.5344, 80.6159, NOW, 1L, null, null, null),
                riderPrincipal(userId)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.INVALID_ORDER_TRANSITION);
                });

        verify(offlineStore).removeRider(riderId);
    }

    @Test
    void handlesRedisOutageSafelyWithoutThrowingInternalError() {
        RiderLocationStore failingStore = mock(RiderLocationStore.class);
        RiderLocationService resilientService = new RiderLocationService(
                riderRepository, failingStore, historyWriter, jdbcTemplate, properties,
                mock(org.springframework.context.ApplicationEventPublisher.class), clock, meterRegistry);

        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));
        when(failingStore.recordLocationAtomic(any(), any(Double.class), any(Double.class), any(Long.class),
                any(), any(), any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        assertThatThrownBy(() -> resilientService.ingestLocation(
                riderId,
                new RiderLocationUpdateRequest(30.2672, -97.7431, NOW, 1L, null, null, null),
                riderPrincipal(userId)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.LOCATION_STORE_UNAVAILABLE);
                });

        assertThat(meterRegistry.get("tomato.rider.location.ingested").tag("outcome", "redis_error").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void heartbeatExpiryCleanupMarksStaleRidersOfflineAndNearbyExcludesThem() {
        UUID freshRider = UUID.randomUUID();
        UUID staleRider = UUID.randomUUID();

        // Stale rider last pinged 75s ago; fresh rider pinged 5s ago
        store.recordLocationAtomic(staleRider, 30.2672, -97.7431, 1L, NOW.minusSeconds(75), NOW.minusSeconds(75), null, null, null);
        store.recordLocationAtomic(freshRider, 30.2672, -97.7431, 1L, NOW.minusSeconds(5), NOW.minusSeconds(5), null, null, null);

        List<NearbyRider> nearbyBeforeCleanup = service.findNearbyOnlineRiders(30.2672, -97.7431, 1000.0, 10);
        assertThat(nearbyBeforeCleanup).extracting(NearbyRider::riderId).containsExactly(freshRider);

        RiderOfflineCleanupScheduler scheduler = new RiderOfflineCleanupScheduler(
                store, properties, jdbcTemplate, clock, meterRegistry);
        int evicted = scheduler.cleanupExpiredRiders();
        assertThat(evicted).isEqualTo(1);
        assertThat(store.getSnapshot(staleRider)).get()
                .extracting(RiderLocationStore.LiveRiderSnapshot::status)
                .isEqualTo("OFFLINE");
        assertThat(store.getSnapshot(freshRider)).get()
                .extracting(RiderLocationStore.LiveRiderSnapshot::status)
                .isEqualTo("ONLINE");

        // Graceful no-op when Redis fails during cleanup
        RiderLocationStore failingStore = mock(RiderLocationStore.class);
        doThrow(new DataAccessException("Redis down") {}).when(failingStore).evictExpiredRiders(any(), anyInt());
        RiderOfflineCleanupScheduler resilientScheduler = new RiderOfflineCleanupScheduler(
                failingStore, properties, jdbcTemplate, clock, meterRegistry);
        assertThat(resilientScheduler.cleanupExpiredRiders()).isZero();
    }

    @Test
    void doesNotRemoveRedisRiderWhenPostgresHeartbeatWasRefreshedDuringCleanup() {
        UUID riderId = UUID.randomUUID();
        RiderLocationStore candidateStore = mock(RiderLocationStore.class);
        when(candidateStore.evictExpiredRiders(any(), anyInt())).thenReturn(List.of(riderId));
        when(jdbcTemplate.batchUpdate(anyString(), any(BatchPreparedStatementSetter.class)))
                .thenReturn(new int[]{0});

        RiderOfflineCleanupScheduler scheduler = new RiderOfflineCleanupScheduler(
                candidateStore, properties, jdbcTemplate, clock, meterRegistry);

        assertThat(scheduler.cleanupExpiredRiders()).isZero();
        verify(candidateStore, never()).removeRider(riderId);
    }

    @Test
    void reconcilesStalePostgresOnlineRidersEvenWhenRedisIsEmpty() {
        RiderLocationStore emptyStore = mock(RiderLocationStore.class);
        when(emptyStore.evictExpiredRiders(any(), anyInt())).thenReturn(List.of());
        when(jdbcTemplate.update(anyString(), any(java.sql.Timestamp.class))).thenReturn(1);

        RiderOfflineCleanupScheduler scheduler = new RiderOfflineCleanupScheduler(
                emptyStore, properties, jdbcTemplate, clock, meterRegistry);

        assertThat(scheduler.cleanupExpiredRiders()).isEqualTo(1);
        verify(emptyStore, never()).removeRider(any());
    }

    @Test
    void concurrentPingsMaintainAtomicSequenceOrderAndRecordIngestionLatency() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AuthenticatedUser principal = riderPrincipal(userId);
        when(riderRepository.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(userId));

        int totalPings = 400;
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {
                final int threadId = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    for (int i = 0; i < totalPings / threads; i++) {
                        long seq = (long) i * threads + threadId + 1;
                        try {
                            service.ingestLocation(
                                    riderId,
                                    new RiderLocationUpdateRequest(30.2672, -97.7431, NOW, seq, null, null, null),
                                    principal);
                            accepted.incrementAndGet();
                        } catch (AppException ex) {
                            if (ApiErrorCode.STALE_LOCATION_SEQUENCE.equals(ex.getCode())) {
                                rejected.incrementAndGet();
                            } else {
                                throw ex;
                            }
                        }
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(accepted.get() + rejected.get()).isEqualTo(totalPings);
        assertThat(accepted.get()).isGreaterThanOrEqualTo(1);
        assertThat(store.getSnapshot(riderId)).get()
                .extracting(RiderLocationStore.LiveRiderSnapshot::sequenceNumber)
                .isEqualTo((long) totalPings);

        Timer latencyTimer = meterRegistry.get("tomato.rider.location.ingestion.latency").timer();
        HistogramSnapshot snapshot = latencyTimer.takeSnapshot();
        double meanMicros = latencyTimer.mean(TimeUnit.MICROSECONDS);
        double maxMicros = latencyTimer.max(TimeUnit.MICROSECONDS);
        System.out.printf("MEASURED_INGESTION_LATENCY count=%d accepted=%d staleRejected=%d mean=%.2fus max=%.2fus%n",
                snapshot.count(), accepted.get(), rejected.get(), meanMicros, maxMicros);
        assertThat(snapshot.count()).isEqualTo(totalPings);
    }

    private AuthenticatedUser riderPrincipal(UUID userId) {
        return new AuthenticatedUser(userId, "rider@test.local", "hash", UserRole.RIDER, true);
    }

    /**
     * Thread-safe test double mirroring the exact semantics of RedisRiderLocationStore Lua scripts.
     */
    private static final class AtomicInMemoryLocationStore implements RiderLocationStore {
        private final Map<UUID, LiveRiderSnapshot> snapshots = new ConcurrentHashMap<>();

        @Override
        public synchronized IngestOutcome recordLocationAtomic(
                UUID riderId, double latitude, double longitude, long sequenceNumber,
                Instant recordedAt, Instant serverReceivedAt,
                BigDecimal accuracyMeters, BigDecimal speedMps, BigDecimal headingDegrees) {
            LiveRiderSnapshot current = snapshots.get(riderId);
            if (current != null) {
                if (sequenceNumber <= current.sequenceNumber()) {
                    return IngestOutcome.STALE_SEQUENCE;
                }
                if (recordedAt.isBefore(current.recordedAt())) {
                    return IngestOutcome.OUT_OF_ORDER_TIMESTAMP;
                }
            }
            snapshots.put(riderId, new LiveRiderSnapshot(
                    riderId, latitude, longitude, sequenceNumber, recordedAt, serverReceivedAt, "ONLINE"));
            return IngestOutcome.ACCEPTED;
        }

        @Override
        public synchronized List<NearbyRider> findNearbyOnlineRiders(
                double latitude, double longitude, double radiusMeters, int limit, Instant minHeartbeatAt) {
            return snapshots.values().stream()
                    .filter(s -> "ONLINE".equals(s.status()) && !s.lastHeartbeatAt().isBefore(minHeartbeatAt))
                    .map(s -> new NearbyRider(s.riderId(), s.latitude(), s.longitude(), 0.0))
                    .sorted(Comparator.comparingDouble(NearbyRider::distanceMeters))
                    .limit(limit)
                    .toList();
        }

        @Override
        public synchronized List<UUID> evictExpiredRiders(Instant cutoff, int maxBatch) {
            // Mirror Redis candidate discovery: do not mutate indexes before PostgreSQL confirms expiry.
            return snapshots.values().stream()
                    .filter(s -> "ONLINE".equals(s.status()) && !s.lastHeartbeatAt().isAfter(cutoff))
                    .limit(maxBatch)
                    .map(LiveRiderSnapshot::riderId)
                    .toList();
        }

        @Override
        public synchronized void removeRider(UUID riderId) {
            LiveRiderSnapshot s = snapshots.get(riderId);
            if (s != null) {
                snapshots.put(riderId, new LiveRiderSnapshot(
                        s.riderId(), s.latitude(), s.longitude(), s.sequenceNumber(),
                        s.recordedAt(), s.lastHeartbeatAt(), "OFFLINE"));
            }
        }

        @Override
        public Optional<LiveRiderSnapshot> getSnapshot(UUID riderId) {
            return Optional.ofNullable(snapshots.get(riderId));
        }
    }
}
