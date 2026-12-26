package com.tomatolive.modules.common.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.api.AuthController;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.auth.service.AuthService;
import com.tomatolive.modules.support.api.SupportController;
import com.tomatolive.modules.support.service.SupportOrchestratorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, SupportController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class
})
@TestPropertySource(properties = {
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
class ApiValidationWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private SupportOrchestratorService supportOrchestratorService;

    @Test
    void returnsStandardErrorEnvelopeForMalformedJsonAndInvalidPayloads() throws Exception {
        // Malformed JSON
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.MALFORMED_REQUEST))
                .andExpect(jsonPath("$.path").value("/api/auth/login"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        // Invalid support question + null orderId
        User customer = new User("cust@test.local", "$2a$04$dummyhash", "Cust", UserRole.CUSTOMER);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
        when(userRepository.findById(customer.getId())).thenReturn(Optional.of(customer));
        String token = "Bearer " + jwtService.generateAccessToken(customer).token();

        mockMvc.perform(post("/api/support/ask")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":null,\"question\":\"a\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.VALIDATION_ERROR))
                .andExpect(jsonPath("$.path").value("/api/support/ask"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }
}
