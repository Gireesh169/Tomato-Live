package com.tomatolive.modules.payment.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.domain.WebhookProcessingStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.payment.service.PaymentWebhookService;
import com.tomatolive.modules.payment.service.WebhookSignatureVerifier;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentWebhookController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class,
        PaymentWebhookService.class,
        WebhookSignatureVerifier.class,
        PaymentWebhookWebTest.FixedClockConfig.class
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
class PaymentWebhookWebTest {

    private static final String TEST_SECRET = "web-test-webhook-signing-secret-value";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-25T09:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private OrderRepository orderRepository;

    @MockitoBean
    private OrderEventRepository orderEventRepository;

    @MockitoBean
    private PaymentRepository paymentRepository;

    @MockitoBean
    private PaymentWebhookEventRepository webhookEventRepository;

    @MockitoBean
    private OutboxEventRepository outboxEventRepository;

    @Test
    void acceptsValidSignedRawBodyWithoutJwt() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = pendingOrder(orderId, new BigDecimal("100.00"), "USD");

        // Deliberate whitespace & trailing decimals to prove raw bytes are verified BEFORE JSON parsing.
        String rawJson = "{\n  \"id\": \"evt_http_1\",\n  \"type\": \"payment.succeeded\",\n  " +
                "\"data\": {\n    \"order_id\": \"" + orderId + "\",\n    \"amount\": 100.00\n  }\n}";
        byte[] rawBytes = rawJson.getBytes(StandardCharsets.UTF_8);
        String sig = WebhookSignatureVerifier.signHeader(TEST_SECRET, FIXED_NOW.getEpochSecond(), rawBytes);

        PaymentWebhookEvent received = PaymentWebhookEvent.create(
                UUID.randomUUID(), "default", "evt_http_1", "payment.succeeded", rawJson,
                true, WebhookProcessingStatus.RECEIVED, FIXED_NOW);
        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(webhookEventRepository.findById(any())).thenReturn(Optional.of(received));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(WebhookSignatureVerifier.SIGNATURE_HEADER, sig)
                        .content(rawBytes))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("processed"))
                .andExpect(jsonPath("$.eventId").value("evt_http_1"))
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.paymentId").isNotEmpty());
    }

    @Test
    void rejectsTamperedBodyInvalidSignatureAndExpiredTimestampWithStandardError() throws Exception {
        UUID orderId = UUID.randomUUID();
        byte[] original = ("{\"id\":\"evt_t\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":100.00}}").getBytes(StandardCharsets.UTF_8);
        byte[] tampered = ("{\"id\":\"evt_t\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\", \"amount\":100.00}}").getBytes(StandardCharsets.UTF_8);

        String sigForOriginal = WebhookSignatureVerifier.signHeader(TEST_SECRET, FIXED_NOW.getEpochSecond(), original);
        String expiredSig = WebhookSignatureVerifier.signHeader(
                TEST_SECRET, FIXED_NOW.minusSeconds(600).getEpochSecond(), original);

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(WebhookSignatureVerifier.SIGNATURE_HEADER, sigForOriginal)
                        .content(tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.INVALID_WEBHOOK_SIGNATURE))
                .andExpect(jsonPath("$.path").value("/api/payments/webhook"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(WebhookSignatureVerifier.SIGNATURE_HEADER, expiredSig)
                        .content(original))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.WEBHOOK_TIMESTAMP_EXPIRED))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void handlesReplayedEventIdempotently() throws Exception {
        UUID orderId = UUID.randomUUID();
        byte[] raw = ("{\"id\":\"evt_replay\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":100.00}}").getBytes(StandardCharsets.UTF_8);
        String sig = WebhookSignatureVerifier.signHeader(TEST_SECRET, FIXED_NOW.getEpochSecond(), raw);

        PaymentWebhookEvent existing = PaymentWebhookEvent.create(
                UUID.randomUUID(), "default", "evt_replay", "payment.succeeded", "{}",
                true, WebhookProcessingStatus.PROCESSED, FIXED_NOW);
        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(webhookEventRepository.findByProviderAndProviderEventId("default", "evt_replay"))
                .thenReturn(Optional.of(existing));

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(WebhookSignatureVerifier.SIGNATURE_HEADER, sig)
                        .content(raw))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("duplicate"))
                .andExpect(jsonPath("$.eventId").value("evt_replay"));
    }

    private Order pendingOrder(UUID id, BigDecimal totalAmount, String currency) {
        try {
            var ctor = Order.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Order order = ctor.newInstance();
            ReflectionTestUtils.setField(order, "id", id);
            ReflectionTestUtils.setField(order, "status", OrderStatus.PENDING_PAYMENT);
            ReflectionTestUtils.setField(order, "currency", currency);
            ReflectionTestUtils.setField(order, "totalAmount", totalAmount);
            return order;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}
