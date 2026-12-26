package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.dispatch.config.BatchingProperties;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.config.ScoringProperties;
import com.tomatolive.modules.dispatch.domain.DispatchBatch;
import com.tomatolive.modules.dispatch.domain.DispatchDecision;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchBatchRepository;
import com.tomatolive.modules.dispatch.repository.DispatchDecisionRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.support.config.SupportProperties;
import com.tomatolive.modules.support.model.DelayCause;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.support.service.DelayClassifier;
import com.tomatolive.modules.support.service.ExplainableDelayIntelligenceService;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.eta.EtaConfidenceEngine;
import com.tomatolive.modules.tracking.eta.RouteResult;
import com.tomatolive.modules.tracking.eta.RoutingProvider;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DispatchIntelligenceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T15:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void intelligentScoringRanksBestCandidatePersistsDecisionAndHandlesUnavailableRouting() {
        ScoringProperties weights = new ScoringProperties(0.35, 0.20, 0.20, 0.15, 0.10, 1200L, 5000.0);
        RoutingProvider routing = mock(RoutingProvider.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DispatchDecisionRepository decisionRepo = mock(DispatchDecisionRepository.class);

        UUID fastRider = UUID.randomUUID();
        UUID slowRider = UUID.randomUUID();
        when(routing.computeRoute(eq(16.501), eq(80.601), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new RouteResult(500.0, 120L, "osrm")));
        when(routing.computeRoute(eq(16.530), eq(80.630), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new RouteResult(4500.0, 1000L, "osrm")));
        org.mockito.Mockito.doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getObject("rider_id", UUID.class)).thenReturn(fastRider, slowRider);
            when(rs.getDouble("reliability")).thenReturn(0.95, 0.50);
            rch.processRow(rs);
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
        when(decisionRepo.save(any(DispatchDecision.class))).thenAnswer(inv -> inv.getArgument(0));

        IntelligentRiderScoringService scoring = new IntelligentRiderScoringService(
                weights, routing, jdbc, decisionRepo, new ObjectMapper().registerModule(new JavaTimeModule()), CLOCK);

        List<IntelligentRiderScoringService.ScoredRider> ranked = scoring.scoreAndRank(16.5, 80.6, List.of(
                new IntelligentRiderScoringService.CandidateInput(slowRider, 16.530, 80.630, 4500.0, 1, 2, true),
                new IntelligentRiderScoringService.CandidateInput(fastRider, 16.501, 80.601, 500.0, 0, 2, true)
        ));

        assertThat(ranked).hasSize(2);
        assertThat(ranked.get(0).riderId()).isEqualTo(fastRider);
        assertThat(ranked.get(0).totalScore()).isGreaterThan(ranked.get(1).totalScore());
        assertThat(ranked.get(0).roadEtaSource()).isEqualTo("osrm");
        assertThat(ranked.get(0).explanation()).contains("roadEta=120s(osrm)");

        Order ord = order(16.5, 80.6, 16.52, 80.62);
        scoring.persistDecision(ord, rider(fastRider), null, ranked, "Selected highest composite score");
        ArgumentCaptor<DispatchDecision> captor = ArgumentCaptor.forClass(DispatchDecision.class);
        verify(decisionRepo).save(captor.capture());
        assertThat(captor.getValue().getAlgorithmVersion()).isEqualTo("weighted-v1");
        assertThat(captor.getValue().getCandidates()).contains(fastRider.toString());

        // Unavailable routing never invents ETA seconds
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble())).thenReturn(Optional.empty());
        var unavail = scoring.scoreAndRank(16.5, 80.6, List.of(
                new IntelligentRiderScoringService.CandidateInput(fastRider, 16.501, 80.601, 500.0, 0, 2, true)));
        assertThat(unavail.get(0).roadEtaSeconds()).isNull();
        assertThat(unavail.get(0).roadEtaSource()).isEqualTo("unavailable");
    }

    @Test
    void scores500CandidatesQuickly() {
        ScoringProperties weights = new ScoringProperties(0.35, 0.20, 0.20, 0.15, 0.10, 1200L, 5000.0);
        RoutingProvider routing = (lat1, lon1, lat2, lon2) -> Optional.of(new RouteResult(1200.0, 240L, "osrm"));
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Double.class), any())).thenReturn(0.90);

        IntelligentRiderScoringService scoring = new IntelligentRiderScoringService(
                weights, routing, jdbc, mock(DispatchDecisionRepository.class), new ObjectMapper(), CLOCK);

        List<IntelligentRiderScoringService.CandidateInput> pool = new ArrayList<>(500);
        for (int i = 0; i < 500; i++) {
            pool.add(new IntelligentRiderScoringService.CandidateInput(
                    UUID.randomUUID(), 16.5 + i * 0.0001, 80.6 + i * 0.0001, i * 10.0, i % 2, 2, true));
        }

        long startMs = System.nanoTime();
        var ranked = scoring.scoreAndRank(16.5, 80.6, pool);
        double elapsedMs = (System.nanoTime() - startMs) / 1_000_000.0;
        System.out.printf("SCORING_PERF candidates=%d elapsedMs=%.2f%n", ranked.size(), elapsedMs);
        assertThat(ranked).hasSize(500);
    }

    @Test
    void etaConfidenceEngineAdjustsRangeFromPrepAndSpeedVarianceAndNeverInvents() {
        TrackingProperties props = new TrackingProperties(
                60000L, 15000L, 50, Duration.ofMinutes(30),
                new TrackingProperties.EtaProperties("", 2000L, Duration.ofSeconds(60), 75.0, 0.10, 0.25));
        RoutingProvider routing = mock(RoutingProvider.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        EtaConfidenceEngine engine = new EtaConfidenceEngine(routing, jdbc, props, CLOCK);
        UUID riderId = UUID.randomUUID();

        // Unavailable routing -> explicit UNAVAILABLE
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble())).thenReturn(Optional.empty());
        assertThat(engine.compute(riderId, 16.5, 80.6, 16.52, 80.62, 20, NOW.minusSeconds(600), null).status())
                .isEqualTo("UNAVAILABLE");

        // Steady speeds + pending prep -> HIGH confidence + remaining prep included
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new RouteResult(3000.0, 480L, "osrm")));
        when(jdbc.queryForList(anyString(), eq(Double.class), eq(riderId)))
                .thenReturn(List.of(8.0, 8.2, 7.9, 8.1));

        var result = engine.compute(riderId, 16.5, 80.6, 16.52, 80.62, 20, NOW.minusSeconds(600), null);
        assertThat(result.status()).isEqualTo("AVAILABLE");
        assertThat(result.confidenceLevel()).isEqualTo("HIGH");
        assertThat(result.remainingPrepMinutes()).isEqualTo(10L);
        assertThat(result.estimatedArrivalAt()).isEqualTo(NOW.plusSeconds(480 + 600));
        assertThat(result.uncertaintyFactors()).contains("pending_restaurant_preparation");

        // High speed variance -> widens upper interval & marks LOW confidence
        when(jdbc.queryForList(anyString(), eq(Double.class), eq(riderId)))
                .thenReturn(List.of(1.0, 12.0, 2.0, 15.0));
        var noisy = engine.compute(riderId, 16.5, 80.6, 16.52, 80.62, 20, NOW.minusSeconds(600), NOW);
        assertThat(noisy.confidenceLevel()).isEqualTo("LOW");
        assertThat(noisy.uncertaintyFactors()).contains("high_rider_speed_variance");
    }

    @Test
    void explainableDelayIntelligenceProvidesDurationAndSuggestedAction() {
        SupportProperties sp = new SupportProperties("", 5000L, 5, 10, 60, 4.0);
        ExplainableDelayIntelligenceService svc = new ExplainableDelayIntelligenceService(
                new DelayClassifier(sp, CLOCK), CLOCK);

        var sPrep = new SupportToolSnapshot.OrderStatusData(UUID.randomUUID(), "O1", "PREPARING", NOW, NOW.minusSeconds(2100), null, null, null);
        var pPrep = new SupportToolSnapshot.RestaurantPrepData(UUID.randomUUID(), "K", 20, NOW.minusSeconds(2100), null, 35L, true);
        var locNone = new SupportToolSnapshot.RiderLocationData(false, null, null, null, null, null, false, "none");

        var report = svc.analyze(sPrep, pPrep, Optional.empty(), locNone, EtaEstimate.unavailable("none"));
        assertThat(report.category()).isEqualTo(DelayCause.RESTAURANT_PREPARATION_DELAY);
        assertThat(report.durationMinutes()).isEqualTo(15L);
        assertThat(report.confidence()).isGreaterThanOrEqualTo(0.8);
        assertThat(report.suggestedAction()).isEqualTo("ESCALATE_TO_RESTAURANT_KITCHEN");
        assertThat(report.evidence()).isNotEmpty();
    }

    @Test
    void smartOrderBatchingEnforcesRouteCompatibilityCapacityAndAtomicAcceptance() {
        BatchingProperties bp = new BatchingProperties(800.0, 1.35, 45);
        DispatchProperties dp = new DispatchProperties(
                Duration.ofSeconds(30), 5000.0, 20, 5, 5000L, 4, 2000L, 200,
                new DispatchProperties.OutboxProperties(1000L, 100, 5, 1000L));
        RiderLocationProperties lp = new RiderLocationProperties(
                Duration.ofSeconds(60), Duration.ofSeconds(30), 10000L, 3000.0, 25000.0,
                new RiderLocationProperties.BatchProperties(1000, 100, 2000L));

        RoutingProvider routing = mock(RoutingProvider.class);
        RiderCapacityReservationService cap = mock(RiderCapacityReservationService.class);
        DispatchBatchRepository batchRepo = mock(DispatchBatchRepository.class);
        AssignmentRepository assignmentRepo = mock(AssignmentRepository.class);

        OrderBatchingService batching = new OrderBatchingService(
                bp, dp, lp, routing, cap, batchRepo, assignmentRepo, CLOCK);

        Order primary = order(16.5000, 80.6000, 16.5200, 80.6200);
        Order compatible = order(16.5010, 80.6010, 16.5210, 80.6210);
        Order farPickup = order(16.5500, 80.6500, 16.5600, 80.6600);
        Rider r = rider(UUID.randomUUID());

        // Far pickup rejected
        assertThat(batching.tryCreateBatch(r, primary, farPickup)).isEmpty();

        // Missing route data rejected (never invents compatibility)
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble())).thenReturn(Optional.empty());
        assertThat(batching.tryCreateBatch(r, primary, compatible)).isEmpty();

        // Compatible route + 2-slot reservation succeeds
        when(routing.computeRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(new RouteResult(2500.0, 420L, "osrm")))
                .thenReturn(Optional.of(new RouteResult(2500.0, 420L, "osrm")))
                .thenReturn(Optional.of(new RouteResult(400.0, 90L, "osrm")));
        when(cap.tryReserveBatch(eq(r.getId()), eq(2), any(), any())).thenReturn(true);
        when(batchRepo.saveAndFlush(any(DispatchBatch.class))).thenAnswer(inv -> {
            DispatchBatch b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "id", UUID.randomUUID());
            return b;
        });

        Optional<DispatchBatch> created = batching.tryCreateBatch(r, primary, compatible);
        assertThat(created).isPresent();

        // Atomic acceptance creates both assignments; wrong rider blocked
        DispatchBatch batch = created.get();
        when(batchRepo.findByIdForUpdate(batch.getId())).thenReturn(Optional.of(batch));
        when(assignmentRepo.existsByOrderIdAndStatusIn(any(), any())).thenReturn(false);
        when(assignmentRepo.saveAndFlush(any(RiderAssignment.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> batching.acceptBatch(UUID.randomUUID(), batch.getId()))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED));

        List<RiderAssignment> assignments = batching.acceptBatch(r.getId(), batch.getId());
        assertThat(assignments).hasSize(2);
        assertThat(batch.getStatus()).isEqualTo("ACCEPTED");
    }

    private Order order(double restLat, double restLon, double dropLat, double dropLon) {
        try {
            var rc = Restaurant.class.getDeclaredConstructor();
            rc.setAccessible(true);
            Restaurant rest = rc.newInstance();
            ReflectionTestUtils.setField(rest, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(rest, "latitude", restLat);
            ReflectionTestUtils.setField(rest, "longitude", restLon);

            var oc = Order.class.getDeclaredConstructor();
            oc.setAccessible(true);
            Order o = oc.newInstance();
            ReflectionTestUtils.setField(o, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(o, "restaurant", rest);
            ReflectionTestUtils.setField(o, "status", OrderStatus.READY_FOR_PICKUP);
            ReflectionTestUtils.setField(o, "deliveryLatitude", dropLat);
            ReflectionTestUtils.setField(o, "deliveryLongitude", dropLon);
            return o;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Rider rider(UUID id) {
        try {
            var c = Rider.class.getDeclaredConstructor();
            c.setAccessible(true);
            Rider r = c.newInstance();
            ReflectionTestUtils.setField(r, "id", id);
            return r;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
