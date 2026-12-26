package com.tomatolive.modules.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.UnconfiguredPaymentProviderAdapter;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.domain.WebhookProcessingStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.domain.OutboxEventStatus;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookServiceTest {

    private static final String TEST_SECRET = "unit-test-webhook-signing-secret-do-not-use-in-prod";
    private static final Instant NOW = Instant.parse("2026-12-25T09:00:00Z");

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderEventRepository orderEventRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentWebhookEventRepository webhookEventRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    private PaymentWebhookProperties properties;
    private PaymentWebhookService service;

    @BeforeEach
    void setUp() {
        properties = new PaymentWebhookProperties(TEST_SECRET, "default", Duration.ofMinutes(5), 1048576);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(properties, clock);
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        service = new PaymentWebhookService(
                verifier,
                properties,
                new ObjectMapper(),
                validator,
                orderRepository,
                orderEventRepository,
                paymentRepository,
                webhookEventRepository,
                outboxEventRepository,
                org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class),
                clock);
    }

    @Test
    void processesValidPaymentSucceededTransactionallyWithAuditAndOutbox() {
        UUID orderId = UUID.randomUUID();
        Order order = pendingOrder(orderId, new BigDecimal("100.00"), "USD");
        byte[] rawBody = paymentBody("evt_valid_1", "payment.succeeded", orderId, "100.00");
        String sig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), rawBody);

        UUID webhookId = UUID.randomUUID();
        PaymentWebhookEvent webhookEvent = PaymentWebhookEvent.create(
                webhookId, "default", "evt_valid_1", "payment.succeeded",
                new String(rawBody, StandardCharsets.UTF_8), true, WebhookProcessingStatus.RECEIVED, NOW);

        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(webhookEventRepository.findById(any())).thenReturn(Optional.of(webhookEvent));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });

        PaymentWebhookResponse response = service.processWebhook(sig, rawBody, "trace-1");

        assertThat(response.status()).isEqualTo("processed");
        assertThat(response.eventId()).isEqualTo("evt_valid_1");
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.paymentId()).isNotNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.getConfirmedAt()).isEqualTo(NOW);
        assertThat(webhookEvent.getProcessingStatus()).isEqualTo(WebhookProcessingStatus.PROCESSED);

        ArgumentCaptor<OrderEvent> auditCaptor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(auditCaptor.capture());
        assertThat(auditCaptor.getValue().getEventType()).isEqualTo("PAYMENT_SUCCEEDED");
        assertThat(auditCaptor.getValue().getFromStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(auditCaptor.getValue().getToStatus()).isEqualTo("CONFIRMED");
        assertThat(auditCaptor.getValue().getTraceId()).isEqualTo("trace-1");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().getAggregateType()).isEqualTo("ORDER");
        assertThat(outboxCaptor.getValue().getAggregateId()).isEqualTo(orderId);
        assertThat(outboxCaptor.getValue().getEventType()).isEqualTo("payment.succeeded");
        assertThat(outboxCaptor.getValue().getStatus()).isEqualTo(OutboxEventStatus.PENDING);
    }

    @Test
    void rejectsInvalidSignatureBeforeTouchingDatabase() {
        byte[] rawBody = paymentBody("evt_bad_sig", "payment.succeeded", UUID.randomUUID(), "100.00");
        String badSig = WebhookSignatureVerifier.signHeader("wrong-secret", NOW.getEpochSecond(), rawBody);

        assertThatThrownBy(() -> service.processWebhook(badSig, rawBody, "trace-2"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode())
                        .isEqualTo(ApiErrorCode.INVALID_WEBHOOK_SIGNATURE));

        verifyNoInteractions(webhookEventRepository, orderRepository, paymentRepository, orderEventRepository, outboxEventRepository);
    }

    @Test
    void rejectsWrongAmountAndCurrencyMismatch() {
        UUID orderId = UUID.randomUUID();
        Order order = pendingOrder(orderId, new BigDecimal("100.00"), "USD");

        PaymentWebhookEvent received = PaymentWebhookEvent.create(
                UUID.randomUUID(), "default", "evt_wrong_amt", "payment.succeeded", "{}", true,
                WebhookProcessingStatus.RECEIVED, NOW);

        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(webhookEventRepository.findById(any())).thenReturn(Optional.of(received));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));

        byte[] wrongAmountBody = paymentBody("evt_wrong_amt", "payment.succeeded", orderId, "99.99");
        String wrongAmountSig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), wrongAmountBody);

        assertThatThrownBy(() -> service.processWebhook(wrongAmountSig, wrongAmountBody, "trace-amt"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.PAYMENT_AMOUNT_MISMATCH);
                });

        byte[] wrongCurrencyBody = ("{\"id\":\"evt_wrong_cur\",\"type\":\"payment.succeeded\"," +
                "\"data\":{\"order_id\":\"" + orderId + "\",\"amount\":100.00,\"currency\":\"EUR\"}}")
                .getBytes(StandardCharsets.UTF_8);
        String wrongCurrencySig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), wrongCurrencyBody);

        assertThatThrownBy(() -> service.processWebhook(wrongCurrencySig, wrongCurrencyBody, "trace-cur"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.PAYMENT_CURRENCY_MISMATCH);
                });

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        verify(paymentRepository, never()).save(any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void rejectsUnknownOrder() {
        UUID orderId = UUID.randomUUID();
        byte[] rawBody = paymentBody("evt_missing_order", "payment.succeeded", orderId, "100.00");
        String sig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), rawBody);

        PaymentWebhookEvent received = PaymentWebhookEvent.create(
                UUID.randomUUID(), "default", "evt_missing_order", "payment.succeeded", "{}", true,
                WebhookProcessingStatus.RECEIVED, NOW);

        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(webhookEventRepository.findById(any())).thenReturn(Optional.of(received));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.processWebhook(sig, rawBody, "trace-404"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ORDER_NOT_FOUND);
                });

        verify(paymentRepository, never()).save(any());
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    void handlesConcurrentDuplicateWebhooksIdempotently() throws Exception {
        UUID orderId = UUID.randomUUID();
        Order order = pendingOrder(orderId, new BigDecimal("100.00"), "USD");
        byte[] rawBody = paymentBody("evt_concurrent_1", "payment.succeeded", orderId, "100.00");
        String sig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), rawBody);

        ConcurrentHashMap<String, PaymentWebhookEvent> storedEvents = new ConcurrentHashMap<>();
        AtomicInteger paymentSaves = new AtomicInteger();
        AtomicInteger auditSaves = new AtomicInteger();
        AtomicInteger outboxSaves = new AtomicInteger();

        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String provider = inv.getArgument(1);
                    String eventId = inv.getArgument(2);
                    String type = inv.getArgument(3);
                    String payload = inv.getArgument(4);
                    PaymentWebhookEvent event = PaymentWebhookEvent.create(
                            id, provider, eventId, type, payload, true, WebhookProcessingStatus.RECEIVED, NOW);
                    return storedEvents.putIfAbsent(provider + ":" + eventId, event) == null ? 1 : 0;
                });
        when(webhookEventRepository.findById(any()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    return storedEvents.values().stream().filter(e -> id.equals(e.getId())).findFirst();
                });
        when(webhookEventRepository.findByProviderAndProviderEventId(anyString(), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(storedEvents.get(inv.getArgument(0) + ":" + inv.getArgument(1))));
        when(orderRepository.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(any(), any()))
                .thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            paymentSaves.incrementAndGet();
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });
        when(orderEventRepository.save(any(OrderEvent.class))).thenAnswer(inv -> {
            auditSaves.incrementAndGet();
            return inv.getArgument(0);
        });
        when(outboxEventRepository.save(any(OutboxEvent.class))).thenAnswer(inv -> {
            outboxSaves.incrementAndGet();
            return inv.getArgument(0);
        });

        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<PaymentWebhookResponse>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return service.processWebhook(sig, rawBody, "trace-c-" + idx);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            long processedCount = 0;
            long duplicateCount = 0;
            for (Future<PaymentWebhookResponse> future : futures) {
                PaymentWebhookResponse res = future.get(5, TimeUnit.SECONDS);
                if ("processed".equals(res.status())) {
                    processedCount++;
                } else if ("duplicate".equals(res.status())) {
                    duplicateCount++;
                }
            }

            assertThat(processedCount).isEqualTo(1);
            assertThat(duplicateCount).isEqualTo(threads - 1);
            assertThat(paymentSaves.get()).isEqualTo(1);
            assertThat(auditSaves.get()).isEqualTo(1);
            assertThat(outboxSaves.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void unconfiguredProviderAdapterRefusesToInventFakePayment() {
        UnconfiguredPaymentProviderAdapter adapter = new UnconfiguredPaymentProviderAdapter(properties);

        assertThatThrownBy(() -> adapter.createPaymentIntent(
                new PaymentInitiationRequest(UUID.randomUUID(), new BigDecimal("50.00"), "USD", "idem-1")))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.PAYMENT_NOT_CONFIGURED);
                });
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

    private byte[] paymentBody(String eventId, String type, UUID orderId, String amount) {
        String json = "{\"id\":\"" + eventId + "\",\"type\":\"" + type + "\"," +
                "\"data\":{\"order_id\":\"" + orderId + "\",\"amount\":" + amount + "}}";
        return json.getBytes(StandardCharsets.UTF_8);
    }
}
