package com.tomatolive.modules.dispatch.api;

import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.dispatch.service.DispatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminDispatchController.class)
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
class AdminDispatchControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private DispatchService dispatchService;

    @Test
    void adminCanRetryEligibleOrderDispatchAndNonAdminIsForbidden() throws Exception {
        UUID orderId = UUID.randomUUID();
        User admin = userWithRole(UserRole.ADMIN, "admin@example.com");
        User rider = userWithRole(UserRole.RIDER, "rider@example.com");

        when(userRepository.findById(admin.getId())).thenReturn(Optional.of(admin));
        when(userRepository.findById(rider.getId())).thenReturn(Optional.of(rider));
        when(dispatchService.retryDispatchIfEligible(eq(orderId), any())).thenReturn(true, false);

        String adminToken = jwtService.generateAccessToken(admin).token();
        String riderToken = jwtService.generateAccessToken(rider).token();

        mockMvc.perform(post("/api/admin/dispatch/orders/{id}/retry", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/dispatch/orders/{id}/retry", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.enqueued").value(true));

        mockMvc.perform(post("/api/admin/dispatch/orders/{id}/retry", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.enqueued").value(false));
    }

    private User userWithRole(UserRole role, String email) {
        User user = new User(email, "hashed", "Test User", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }
}
