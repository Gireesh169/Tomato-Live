package com.tomatolive.modules.tracking.eta;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EtaServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    private TrackingProperties properties(String baseUrl) {
        return new TrackingProperties(
                60000L, 15000L, 50, Duration.ofMinutes(30),
                new TrackingProperties.EtaProperties(baseUrl, 2000L, Duration.ofSeconds(60), 75.0, 0.10, 0.25));
    }

    @Test
    void computesConfidenceRangeAndCachesUntilRiderMovesMaterially() {
        RoutingProvider routing = mock(RoutingProvider.class);
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new RouteResult(4200.0, 600L, "osrm")));

        EtaService etaService = new EtaService(routing, properties("http://osrm.local"), Clock.fixed(NOW, ZoneOffset.UTC));
        UUID orderId = UUID.randomUUID();

        EtaEstimate first = etaService.estimateEta(orderId, 30.2672, -97.7431, 30.2972, -97.7431);
        assertThat(first.status()).isEqualTo("AVAILABLE");
        assertThat(first.durationSeconds()).isEqualTo(600L);
        assertThat(first.distanceMeters()).isEqualTo(4200.0);
        assertThat(first.estimatedArrivalAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(first.earliestArrivalAt()).isEqualTo(NOW.plusSeconds(540));
        assertThat(first.latestArrivalAt()).isEqualTo(NOW.plusSeconds(750));

        // Tiny move (~11m) reuses cache without calling routing provider again
        EtaEstimate cached = etaService.estimateEta(orderId, 30.2673, -97.7431, 30.2972, -97.7431);
        assertThat(cached).isEqualTo(first);
        verify(routing, times(1)).computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());

        // Material move (~220m) triggers recalculation
        etaService.estimateEta(orderId, 30.2692, -97.7431, 30.2972, -97.7431);
        verify(routing, times(2)).computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    void returnsExplicitUnavailableEtaWhenRoutingProviderHasNoData() {
        RoutingProvider emptyProvider = mock(RoutingProvider.class);
        when(emptyProvider.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.empty());

        EtaService etaService = new EtaService(emptyProvider, properties(""), Clock.fixed(NOW, ZoneOffset.UTC));
        EtaEstimate estimate = etaService.estimateEta(UUID.randomUUID(), 30.2672, -97.7431, 30.2972, -97.7431);

        assertThat(estimate.status()).isEqualTo("UNAVAILABLE");
        assertThat(estimate.estimatedArrivalAt()).isNull();
        assertThat(estimate.earliestArrivalAt()).isNull();
        assertThat(estimate.latestArrivalAt()).isNull();
        assertThat(estimate.reason()).isNotBlank();

        // Real OsrmRoutingProvider with blank base URL never invents an ETA
        OsrmRoutingProvider unconfigured = new OsrmRoutingProvider(properties(""), new ObjectMapper());
        assertThat(unconfigured.computeRoute(30.2672, -97.7431, 30.2972, -97.7431)).isEmpty();
    }
}
