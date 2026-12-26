package com.tomatolive.modules.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.config.ProductionConfigValidator;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.adapter.PaymentProviderAdapter;
import com.tomatolive.modules.payment.adapter.RazorpayPaymentProviderAdapter;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.api.dto.RazorpayVerifyRequest;
import com.tomatolive.modules.payment.config.RazorpayProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RazorpayIntegrationTest {

    private static final String TEST_KEY_ID = "rzp_test_mock_key_id";
    private static final String TEST_KEY_SECRET = "mock_key_secret_never_exposed_to_fe";
    private static final String TEST_WEBHOOK_SECRET = "mock_webhook_secret_only_for_tests";
    private static final Instant NOW = Instant.parse("2026-12-26T05:00:00Z");

    private RazorpayProperties properties;
    private RazorpaySignatureVerifier verifier;
    private OrderRepository orderRepository;
    private OrderEventRepository orderEventRepository;
    private PaymentRepository paymentRepository;
    private PaymentWebhookEventRepository webhookEventRepository;
    private OutboxEventRepository outboxEventRepository;
    private ApplicationEventPublisher eventPublisher;
    private RazorpayPaymentService razorpayPaymentService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        properties = new RazorpayProperties(
                TEST_KEY_ID, TEST_KEY_SECRET, TEST_WEBHOOK_SECRET, "test", "https://api.razorpay.com", 2000, 3000);
        verifier = new RazorpaySignatureVerifier(properties);
        orderRepository = mock(OrderRepository.class);
        orderEventRepository = mock(OrderEventRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        webhookEventRepository = mock(PaymentWebhookEventRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        objectMapper = new ObjectMapper();
        razorpayPaymentService = new RazorpayPaymentService(
                verifier, orderRepository, orderEventRepository, paymentRepository,
                webhookEventRepository, outboxEventRepository, new AuthorizationGuards(),
                objectMapper, eventPublisher, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void amountConversionToPaiseIsExactAndRejectsInvalidValues() {
        assertThat(RazorpayPaymentProviderAdapter.toSubunits(new BigDecimal("620.00"))).isEqualTo(62000L);
        assertThat(RazorpayPaymentProviderAdapter.toSubunits(new BigDecimal("199.50"))).isEqualTo(19950L);

        assertThatThrownBy(() -> RazorpayPaymentProviderAdapter.toSubunits(BigDecimal.ZERO))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.PAYMENT_AMOUNT_MISMATCH);
        assertThatThrownBy(() -> RazorpayPaymentProviderAdapter.toSubunits(new BigDecimal("10.123")))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.PAYMENT_AMOUNT_MISMATCH);
    }

    @Test
    void createsRazorpayOrderWithoutExposingSecretAndHandlesMismatchAndTimeout() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RazorpayPaymentProviderAdapter adapter = new RazorpayPaymentProviderAdapter(properties, builder.build());

        UUID orderId = UUID.randomUUID();
        server.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"id\":\"order_RzpTest123\",\"amount\":62000,\"currency\":\"INR\",\"status\":\"created\"}",
                        MediaType.APPLICATION_JSON));

        PaymentInitiationResult result = adapter.createPaymentIntent(
                new PaymentInitiationRequest(orderId, new BigDecimal("620.00"), "INR", "idem-" + orderId));
        assertThat(result.provider()).isEqualTo("razorpay");
        assertThat(result.providerOrderId()).isEqualTo("order_RzpTest123");
        assertThat(result.providerPaymentId()).isNull();
        assertThat(result.publicKeyId()).isEqualTo(TEST_KEY_ID);
        assertThat(result.amountSubunits()).isEqualTo(62000L);
        assertThat(result.toString()).doesNotContain(TEST_KEY_SECRET);
        server.verify();

        // Mismatched amount response rejected
        server.reset();
        server.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andRespond(withSuccess(
                        "{\"id\":\"order_Bad\",\"amount\":100,\"currency\":\"INR\",\"status\":\"created\"}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> adapter.createPaymentIntent(
                new PaymentInitiationRequest(orderId, new BigDecimal("620.00"), "INR", "idem-2")))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("status", HttpStatus.BAD_GATEWAY);

        // Timeout handled cleanly
        server.reset();
        server.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));
        assertThatThrownBy(() -> adapter.createPaymentIntent(
                new PaymentInitiationRequest(orderId, new BigDecimal("620.00"), "INR", "idem-3")))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("status", HttpStatus.BAD_GATEWAY);
    }

    @Test
    void duplicateInitiationReusesExistingPendingRazorpayOrder() {
        User customerUser = user(UserRole.CUSTOMER);
        Order order = pendingOrder(customerUser, new BigDecimal("620.00"), "INR");
        Payment pending = Payment.pendingWithProviderOrder(order, "razorpay", "order_Existing1", new BigDecimal("620.00"), "INR");
        PaymentProviderAdapter adapter = mock(PaymentProviderAdapter.class);
        when(adapter.providerName()).thenReturn("razorpay");
        when(orderRepository.findDetailedById(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(order.getId(), List.of(PaymentStatus.PENDING)))
                .thenReturn(Optional.of(pending));

        PaymentService paymentService = new PaymentService(orderRepository, paymentRepository, adapter, properties);
        PaymentInitiationResult result = paymentService.initiatePayment(order.getId(), auth(customerUser), "idem-dup");

        assertThat(result.providerOrderId()).isEqualTo("order_Existing1");
        assertThat(result.amountSubunits()).isEqualTo(62000L);
        verify(adapter, never()).createPaymentIntent(any());
    }

    @Test
    void verifiesValidCheckoutSignatureAndRejectsInvalidSignatureAndWrongOrder() {
        User customerUser = user(UserRole.CUSTOMER);
        Order order = pendingOrder(customerUser, new BigDecimal("620.00"), "INR");
        Order otherOrder = pendingOrder(customerUser, new BigDecimal("100.00"), "INR");
        Payment payment = Payment.pendingWithProviderOrder(order, "razorpay", "order_RzpVerify1", new BigDecimal("620.00"), "INR");
        ReflectionTestUtils.setField(payment, "id", UUID.randomUUID());

        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdForUpdate(otherOrder.getId())).thenReturn(Optional.of(otherOrder));
        when(paymentRepository.findByProviderAndProviderOrderId("razorpay", "order_RzpVerify1"))
                .thenReturn(Optional.of(payment));

        String validSig = RazorpaySignatureVerifier.signHex(
                TEST_KEY_SECRET, "order_RzpVerify1|pay_Rzp123".getBytes(StandardCharsets.UTF_8));

        // Wrong order rejected
        assertThatThrownBy(() -> razorpayPaymentService.verifyCheckoutPayment(
                otherOrder.getId(),
                new RazorpayVerifyRequest("order_RzpVerify1", "pay_Rzp123", validSig),
                auth(customerUser), "tr-1"))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.ACCESS_DENIED);

        // Invalid signature rejected
        assertThatThrownBy(() -> razorpayPaymentService.verifyCheckoutPayment(
                order.getId(),
                new RazorpayVerifyRequest("order_RzpVerify1", "pay_Rzp123", "deadbeef"),
                auth(customerUser), "tr-2"))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.INVALID_WEBHOOK_SIGNATURE);

        // Valid signature succeeds and confirms order
        PaymentResponse resp = razorpayPaymentService.verifyCheckoutPayment(
                order.getId(),
                new RazorpayVerifyRequest("order_RzpVerify1", "pay_Rzp123", validSig),
                auth(customerUser), "tr-3");
        assertThat(resp.status()).isEqualTo("CAPTURED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        verify(outboxEventRepository).save(any(OutboxEvent.class));
        verify(eventPublisher).publishEvent(any(Object.class));
    }

    @Test
    void processesValidWebhookRejectsBadSignatureHandlesDuplicatesAndFailures() {
        User customerUser = user(UserRole.CUSTOMER);
        Order order = pendingOrder(customerUser, new BigDecimal("620.00"), "INR");
        Payment payment = Payment.pendingWithProviderOrder(order, "razorpay", "order_Wh1", new BigDecimal("620.00"), "INR");
        ReflectionTestUtils.setField(payment, "id", UUID.randomUUID());

        byte[] capturedBody = ("{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":"
                + "{\"id\":\"pay_Wh1\",\"order_id\":\"order_Wh1\",\"amount\":62000,\"currency\":\"INR\"}}}}")
                .getBytes(StandardCharsets.UTF_8);
        String validWebhookSig = RazorpaySignatureVerifier.signHex(TEST_WEBHOOK_SECRET, capturedBody);

        // Invalid signature rejected
        assertThatThrownBy(() -> razorpayPaymentService.processWebhook("badhex", "evt_1", capturedBody, "tr-1"))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.INVALID_WEBHOOK_SIGNATURE);

        // Valid webhook processed
        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        PaymentWebhookEvent whRow = mock(PaymentWebhookEvent.class);
        when(webhookEventRepository.findById(any())).thenReturn(Optional.of(whRow));
        when(paymentRepository.findByProviderAndProviderOrderId("razorpay", "order_Wh1"))
                .thenReturn(Optional.of(payment));
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        PaymentWebhookResponse first = razorpayPaymentService.processWebhook(validWebhookSig, "evt_1", capturedBody, "tr-2");
        assertThat(first.status()).isEqualTo("processed");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        // Duplicate webhook ignored atomically
        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(webhookEventRepository.findByProviderAndProviderEventId("razorpay", "evt_1"))
                .thenReturn(Optional.of(whRow));
        PaymentWebhookResponse dup = razorpayPaymentService.processWebhook(validWebhookSig, "evt_1", capturedBody, "tr-3");
        assertThat(dup.status()).isEqualTo("duplicate");

        // Payment failure keeps order from confirming
        Order failedOrder = pendingOrder(customerUser, new BigDecimal("500.00"), "INR");
        Payment failedPayment = Payment.pendingWithProviderOrder(failedOrder, "razorpay", "order_Fail1", new BigDecimal("500.00"), "INR");
        ReflectionTestUtils.setField(failedPayment, "id", UUID.randomUUID());
        byte[] failBody = ("{\"event\":\"payment.failed\",\"payload\":{\"payment\":{\"entity\":"
                + "{\"id\":\"pay_Fail1\",\"order_id\":\"order_Fail1\",\"amount\":50000,\"currency\":\"INR\",\"error_code\":\"BAD_CARD\",\"error_description\":\"Declined\"}}}}")
                .getBytes(StandardCharsets.UTF_8);
        String failSig = RazorpaySignatureVerifier.signHex(TEST_WEBHOOK_SECRET, failBody);
        when(webhookEventRepository.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(1);
        when(paymentRepository.findByProviderAndProviderOrderId("razorpay", "order_Fail1"))
                .thenReturn(Optional.of(failedPayment));
        when(orderRepository.findByIdForUpdate(failedOrder.getId())).thenReturn(Optional.of(failedOrder));

        razorpayPaymentService.processWebhook(failSig, "evt_fail_1", failBody, "tr-4");
        assertThat(failedPayment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failedOrder.getStatus()).isEqualTo(OrderStatus.FAILED);
    }

    @Test
    void productionValidatorRejectsRazorpayTestModeAndPartialCredentials() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.payments.razorpay.key-id", "rzp_test_abc123")
                .withProperty("app.payments.razorpay.key-secret", "secret_abc")
                .withProperty("app.payments.razorpay.mode", "test");
        env.setActiveProfiles("prod");
        ProductionConfigValidator validator = new ProductionConfigValidator(
                env, "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8", "whsec_valid_secret_value",
                "Str0ngD!bPassw0rd!", "https://app.tomatolive.internal", false);
        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("test mode");

        MockEnvironment partialEnv = new MockEnvironment()
                .withProperty("app.payments.razorpay.key-id", "rzp_live_abc123");
        partialEnv.setActiveProfiles("prod");
        ProductionConfigValidator partialValidator = new ProductionConfigValidator(
                partialEnv, "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8", "whsec_valid_secret_value",
                "Str0ngD!bPassw0rd!", "https://app.tomatolive.internal", false);
        assertThatThrownBy(partialValidator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("both be set");
    }

    private static User user(UserRole role) {
        User u = new User(role.name().toLowerCase() + "@tomato.local", "hash", role.name(), role);
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        return u;
    }

    private static AuthenticatedUser auth(User u) {
        return AuthenticatedUser.from(u);
    }

    private static Order pendingOrder(User customerUser, BigDecimal total, String currency) {
        Customer customer = new Customer(customerUser);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
        User owner = user(UserRole.RESTAURANT);
        Restaurant rest = Restaurant.active(owner, "slug-" + UUID.randomUUID(), "Test Rest", "Addr",
                "City", "520001", "IN", 16.5, 80.6, "Asia/Kolkata", (short) 20);
        ReflectionTestUtils.setField(rest, "id", UUID.randomUUID());
        Order order = Order.place("TL-1234", customer, rest, currency, total,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "Addr", "City", "520001", 16.5, 80.6, null, NOW);
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        return order;
    }
}
