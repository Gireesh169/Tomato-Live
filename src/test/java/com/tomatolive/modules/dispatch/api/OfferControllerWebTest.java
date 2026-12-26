package com.tomatolive.modules.dispatch.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.dispatch.api.dto.OfferAcceptResponse;
import com.tomatolive.modules.dispatch.api.dto.OfferResponse;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
import com.tomatolive.modules.dispatch.service.OfferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OfferController.class)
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
class OfferControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private OfferService offerService;

    @Test
    void listsAndAcceptsOffersAndBlocksUnauthenticatedAndCustomerAccess() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-25T10:00:00Z");

        User rider = stubUser("rider@test.local", UserRole.RIDER);
        User customer = stubUser("customer@test.local", UserRole.CUSTOMER);

        when(offerService.getRiderOffers(eq(riderId), any(), eq(false)))
                .thenReturn(List.of(new OfferResponse(
                        offerId, orderId, riderId, DispatchOfferStatus.PENDING,
                        450, new BigDecimal("5.00"), "USD", now, now.plusSeconds(30), null)));

        when(offerService.acceptOffer(eq(riderId), eq(offerId), any(), any()))
                .thenReturn(new OfferAcceptResponse(
                        offerId, orderId, riderId, assignmentId,
                        DispatchOfferStatus.ACCEPTED, RiderAssignmentStatus.ASSIGNED, now, false));

        mockMvc.perform(get("/api/riders/" + riderId + "/offers"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.UNAUTHORIZED));

        mockMvc.perform(post("/api/riders/" + riderId + "/offers/" + offerId + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, bearer(customer)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));

        mockMvc.perform(get("/api/riders/" + riderId + "/offers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(rider)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers[0].offer_id").value(offerId.toString()))
                .andExpect(jsonPath("$.offers[0].order_id").value(orderId.toString()));

        mockMvc.perform(post("/api/riders/" + riderId + "/offers/" + offerId + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, bearer(rider)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assignmentId").value(assignmentId.toString()))
                .andExpect(jsonPath("$.offerStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.assignmentStatus").value("ASSIGNED"));
    }

    private User stubUser(String email, UserRole role) {
        User user = new User(email, "$2a$04$dummyhash", "Test User", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateAccessToken(user).token();
    }
}
