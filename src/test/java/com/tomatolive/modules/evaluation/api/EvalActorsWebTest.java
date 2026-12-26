package com.tomatolive.modules.evaluation.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.evaluation.api.dto.EvalActorsResponse;
import com.tomatolive.modules.evaluation.service.EvalActorsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EvalActorsController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class
})
@TestPropertySource(properties = {
        "app.eval.actors-enabled=true",
        "app.security.bcrypt-strength=4",
        "app.security.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWYwMTIzNDU2Nzg5YWJjZGVm",
        "app.security.jwt.issuer=tomato-live",
        "app.security.jwt.access-token-ttl=PT15M",
        "app.security.jwt.refresh-token-ttl=P7D",
        "app.payments.webhook.secret=web-test-webhook-signing-secret-value",
        "app.payments.webhook.provider=default",
        "app.payments.webhook.timestamp-tolerance=PT5M",
        "app.payments.webhook.max-body-bytes=1048576",
        "app.rider-location.heartbeat-timeout=PT60S",
        "app.rider-location.max-future-clock-skew=PT30S",
        "app.rider-location.cleanup-interval-ms=10000",
        "app.rider-location.default-search-radius-meters=3000",
        "app.rider-location.max-search-radius-meters=25000",
        "app.rider-location.batch.queue-capacity=1000",
        "app.rider-location.batch.batch-size=100",
        "app.rider-location.batch.flush-interval-ms=2000",
        "app.dispatch.offer-ttl=PT30S",
        "app.dispatch.search-radius-meters=5000",
        "app.dispatch.max-candidates=20",
        "app.dispatch.max-retries=5",
        "app.dispatch.retry-delay-ms=5000",
        "app.dispatch.worker-concurrency=4",
        "app.dispatch.offer-expiry-scan-ms=2000",
        "app.dispatch.offer-expiry-batch-size=200",
        "app.dispatch.outbox.poll-interval-ms=1000",
        "app.dispatch.outbox.batch-size=100",
        "app.dispatch.outbox.max-attempts=8",
        "app.dispatch.outbox.base-backoff-ms=1000",
        "app.tracking.sse-timeout-ms=60000",
        "app.tracking.heartbeat-interval-ms=15000",
        "app.tracking.replay-buffer-size=50",
        "app.tracking.replay-ttl=PT30M",
        "app.tracking.eta.routing-base-url=",
        "app.tracking.eta.routing-timeout-ms=2000",
        "app.tracking.eta.cache-ttl=PT60S",
        "app.tracking.eta.min-recalc-distance-meters=75",
        "app.tracking.eta.confidence-lower-ratio=0.10",
        "app.tracking.eta.confidence-upper-ratio=0.25",
        "app.support.ai-service-base-url=",
        "app.support.ai-service-timeout-ms=5000",
        "app.support.assignment-delay-threshold-minutes=5",
        "app.support.transit-delay-buffer-minutes=10",
        "app.support.location-stale-seconds=60",
        "app.support.congestion-speed-threshold-mps=4.0"
})
class EvalActorsWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private EvalActorsService evalActorsService;

    @Test
    void matchesExactInputAndResponseJsonContractAndValidatesLimits() throws Exception {
        UUID rider1 = UUID.randomUUID();
        UUID rider2 = UUID.randomUUID();
        UUID rest1 = UUID.randomUUID();
        UUID cust1 = UUID.randomUUID();
        UUID cust2 = UUID.randomUUID();

        when(evalActorsService.createActors(any())).thenReturn(new EvalActorsResponse(
                List.of(
                        new EvalActorsResponse.RiderActor(rider1, "jwt-r1", 2),
                        new EvalActorsResponse.RiderActor(rider2, "jwt-r2", 2)),
                List.of(new EvalActorsResponse.SimpleActor(rest1, "jwt-rest1")),
                List.of(
                        new EvalActorsResponse.SimpleActor(cust1, "jwt-c1"),
                        new EvalActorsResponse.SimpleActor(cust2, "jwt-c2"))));

        String requestBody = """
                {"riders":2,"restaurants":1,"customers":2,"near":{"lat":16.5,"lng":80.6},"rider_capacity":2}
                """;

        mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riders.length()").value(2))
                .andExpect(jsonPath("$.riders[0].id").value(rider1.toString()))
                .andExpect(jsonPath("$.riders[0].token").value("jwt-r1"))
                .andExpect(jsonPath("$.riders[0].capacity").value(2))
                .andExpect(jsonPath("$.restaurants.length()").value(1))
                .andExpect(jsonPath("$.restaurants[0].id").value(rest1.toString()))
                .andExpect(jsonPath("$.restaurants[0].token").value("jwt-rest1"))
                .andExpect(jsonPath("$.customers.length()").value(2))
                .andExpect(jsonPath("$.customers[0].id").value(cust1.toString()))
                .andExpect(jsonPath("$.customers[0].token").value("jwt-c1"));

        // Invalid limits rejected (rider_capacity > 10, lat > 90)
        String invalidBody = """
                {"riders":2,"restaurants":1,"customers":2,"near":{"lat":95.0,"lng":80.6},"rider_capacity":50}
                """;
        mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.VALIDATION_ERROR));
    }
}
