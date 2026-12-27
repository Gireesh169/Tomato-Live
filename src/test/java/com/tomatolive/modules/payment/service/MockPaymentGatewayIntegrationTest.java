package com.tomatolive.modules.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.DemoPaymentProviderAdapter;
import com.tomatolive.modules.payment.adapter.MockPaymentProviderAdapter;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.adapter.PaymentProviderAdapter;
import com.tomatolive.modules.payment.adapter.UnconfiguredPaymentProviderAdapter;
import com.tomatolive.modules.payment.api.DevPaymentWebhookController;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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

class MockPaymentGatewayIntegrationTest {

    private static final String TEST_SECRET = "mock-gateway-test-webhook-secret-value";
    private static final Instant NOW = Instant.parse("2026-12-26T18:30:00Z");

    @Configuration
    static class DevSimulatorCollaboratorsConfig {
        @Bean
        OrderRepository orderRepository() { return mock(OrderRepository.class); }
        @Bean
        AuthorizationGuards authorizationGuards() { return new AuthorizationGuards(); }
        @Bean
        PaymentWebhookProperties paymentWebhookProperties() {
            return new PaymentWebhookProperties(TEST_SECRET, "mock", Duration.ofMinutes(5), 1048576);
        }
        @Bean
        PaymentWebhookService paymentWebhookService() { return mock(PaymentWebhookService.class); }
        @Bean
        ObjectMapper objectMapper() { return new ObjectMapper(); }
        @Bean
        Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }

    @Test
    void mockAdapterActivatesOnlyInDevWithMockProviderAndNeverInProdOrStaging() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(MockPaymentProviderAdapter.class, UnconfiguredPaymentProviderAdapter.class)
                .withBean(PaymentWebhookProperties.class,
                        () -> new PaymentWebhookProperties(TEST_SECRET, "mock", Duration.ofMinutes(5), 1048576));

        runner.withPropertyValues("spring.profiles.active=api", "app.payments.webhook.provider=mock")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(MockPaymentProviderAdapter.class);
                    assertThat(ctx).doesNotHaveBean(UnconfiguredPaymentProviderAdapter.class);
                    assertThat(ctx.getBean(PaymentProviderAdapter.class).providerName()).isEqualTo("mock");
                });

        runner.withPropertyValues("spring.profiles.active=api", "app.payments.webhook.provider=default")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(MockPaymentProviderAdapter.class);
                    assertThat(ctx).hasSingleBean(UnconfiguredPaymentProviderAdapter.class);
                    assertThatThrownBy(() -> ctx.getBean(PaymentProviderAdapter.class)
                            .createPaymentIntent(new PaymentInitiationRequest(
                                    UUID.randomUUID(), new BigDecimal("100.00"), "INR", "idem-fb")))
                            .isInstanceOf(AppException.class)
                            .hasFieldOrPropertyWithValue("code", ApiErrorCode.PAYMENT_NOT_CONFIGURED);
                });

        for (String envProfile : List.of("prod", "staging")) {
            runner.withPropertyValues("spring.profiles.active=" + envProfile, "app.payments.webhook.provider=mock")
                    .run(ctx -> {
                        assertThat(ctx).doesNotHaveBean(MockPaymentProviderAdapter.class);
                        assertThat(ctx).hasSingleBean(UnconfiguredPaymentProviderAdapter.class);
                    });
        }
    }

    @Test
    void demoAdapterIsAvailableOnlyWhenExplicitDemoModeIsEnabledAndNeverCapturesOnInitiation() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(DemoPaymentProviderAdapter.class, UnconfiguredPaymentProviderAdapter.class)
                .withBean(PaymentWebhookProperties.class,
                        () -> new PaymentWebhookProperties(TEST_SECRET, "demo", Duration.ofMinutes(5), 1048576));

        runner.withPropertyValues("app.demo-mode=true")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(DemoPaymentProviderAdapter.class);
                    assertThat(ctx).doesNotHaveBean(UnconfiguredPaymentProviderAdapter.class);
                    PaymentInitiationResult result = ctx.getBean(PaymentProviderAdapter.class)
                            .createPaymentIntent(new PaymentInitiationRequest(
                                    UUID.randomUUID(), new BigDecimal("125.00"), "INR", "demo-test"));
                    assertThat(result.provider()).isEqualTo("demo");
                    assertThat(result.providerOrderId()).startsWith("demo_order_");
                    assertThat(result.status()).isEqualTo("PENDING");
                });

        runner.withPropertyValues("app.demo-mode=false")
                .run(ctx -> {
                    assertThat(ctx).doesNotHaveBean(DemoPaymentProviderAdapter.class);
                    assertThat(ctx).hasSingleBean(UnconfiguredPaymentProviderAdapter.class);
                });
    }

    @Test
    void devWebhookSimulatorIsDisabledInProdStagingAndWhenFlagIsFalse() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(DevSimulatorCollaboratorsConfig.class, DevPaymentWebhookController.class);

        runner.withPropertyValues("spring.profiles.active=api", "app.payments.dev-simulation-enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(DevPaymentWebhookController.class));

        runner.withPropertyValues("spring.profiles.active=api", "app.payments.dev-simulation-enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevPaymentWebhookController.class));

        runner.withPropertyValues("spring.profiles.active=prod", "app.payments.dev-simulation-enabled=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevPaymentWebhookController.class));

        runner.withPropertyValues(
                        "spring.profiles.active=prod",
                        "app.demo-mode=true",
                        "app.payments.webhook.provider=demo",
                        "app.payments.dev-simulation-enabled=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(DevPaymentWebhookController.class));

        runner.withPropertyValues(
                        "spring.profiles.active=staging",
                        "app.demo-mode=true",
                        "app.payments.webhook.provider=demo",
                        "app.payments.dev-simulation-enabled=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevPaymentWebhookController.class));
    }

    @Test
    void paymentServiceRejectsInvalidOrderStatesOnInitiation() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        PaymentRepository payRepo = mock(PaymentRepository.class);
        MockPaymentProviderAdapter adapter = new MockPaymentProviderAdapter();
        MockEnvironment devEnv = new MockEnvironment().withProperty("app.payments.dev-simulation-enabled", "true");
        devEnv.setActiveProfiles("api");
        PaymentService service = new PaymentService(orderRepo, payRepo, adapter, devEnv);

        User customerUser = user(UserRole.CUSTOMER);
        Order confirmed = pendingOrder(customerUser, new BigDecimal("350.00"), "INR");
        confirmed.markConfirmed(NOW);
        when(orderRepo.findDetailedById(confirmed.getId())).thenReturn(Optional.of(confirmed));

        assertThatThrownBy(() -> service.initiatePayment(
                confirmed.getId(), AuthenticatedUser.from(customerUser), "idem-invalid-state"))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("status", HttpStatus.CONFLICT)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.INVALID_ORDER_TRANSITION);
        verify(payRepo, never()).save(any());

        // PaymentOptions reflects dev simulation strictly outside prod/staging
        assertThat(service.getPaymentOptions(confirmed.getId(), AuthenticatedUser.from(customerUser)))
                .isEqualTo(new PaymentService.PaymentOptions("mock", true));

        MockEnvironment prodEnv = new MockEnvironment().withProperty("app.payments.dev-simulation-enabled", "true");
        prodEnv.setActiveProfiles("prod");
        PaymentService prodService = new PaymentService(orderRepo, payRepo, adapter, prodEnv);
        assertThat(prodService.getPaymentOptions(confirmed.getId(), AuthenticatedUser.from(customerUser)).devSimulationEnabled())
                .isFalse();

        MockEnvironment demoEnv = new MockEnvironment()
                .withProperty("app.demo-mode", "true")
                .withProperty("app.payments.dev-simulation-enabled", "true");
        demoEnv.setActiveProfiles("prod");
        PaymentService demoService = new PaymentService(orderRepo, payRepo, new DemoPaymentProviderAdapter(), demoEnv);
        assertThat(demoService.getPaymentOptions(confirmed.getId(), AuthenticatedUser.from(customerUser)))
                .isEqualTo(new PaymentService.PaymentOptions("demo", true));
    }

    @Test
    void devSimulatorSignsRealWebhookForSuccessAndFailureAndEnforcesOwnership() throws Exception {
        OrderRepository orderRepo = mock(OrderRepository.class);
        OrderEventRepository eventRepo = mock(OrderEventRepository.class);
        PaymentRepository payRepo = mock(PaymentRepository.class);
        PaymentWebhookEventRepository whRepo = mock(PaymentWebhookEventRepository.class);
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        PaymentWebhookProperties props = new PaymentWebhookProperties(
                TEST_SECRET, "mock", Duration.ofMinutes(5), 1048576);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(props, clock);
        PaymentWebhookService whService = new PaymentWebhookService(
                verifier, props, new ObjectMapper(), validator, orderRepo, eventRepo,
                payRepo, whRepo, outboxRepo, publisher, clock);
        DevPaymentWebhookController controller = new DevPaymentWebhookController(
                orderRepo, new AuthorizationGuards(), props, whService, new ObjectMapper(), clock);

        User owner = user(UserRole.CUSTOMER);
        User other = user(UserRole.CUSTOMER);
        Order order = pendingOrder(owner, new BigDecimal("620.00"), "INR");
        Payment pending = Payment.pendingWithProviderOrder(order, "mock", "mock_order_abc", new BigDecimal("620.00"), "INR");
        ReflectionTestUtils.setField(pending, "id", UUID.randomUUID());

        when(orderRepo.findDetailedById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepo.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(payRepo.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(Optional.of(pending));
        when(whRepo.insertIfAbsent(any(), anyString(), anyString(), anyString(), anyString(), any())).thenReturn(1);
        PaymentWebhookEvent whRow = mock(PaymentWebhookEvent.class);
        when(whRepo.findById(any())).thenReturn(Optional.of(whRow));

        // Cross-customer simulation denied
        assertThatThrownBy(() -> controller.simulate(
                order.getId(), "succeeded", AuthenticatedUser.from(other), new MockHttpServletRequest()))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.ACCESS_DENIED);

        // Invalid outcome rejected
        assertThatThrownBy(() -> controller.simulate(
                order.getId(), "banana", AuthenticatedUser.from(owner), new MockHttpServletRequest()))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.VALIDATION_ERROR);

        // Valid simulated success confirms order and captures payment
        ResponseEntity<PaymentWebhookResponse> okResp = controller.simulate(
                order.getId(), "succeeded", AuthenticatedUser.from(owner), new MockHttpServletRequest());
        assertThat(okResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(okResp.getBody().status()).isEqualTo("processed");
        assertThat(pending.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        // Valid simulated failure on a fresh order fails payment and never confirms order
        Order failOrder = pendingOrder(owner, new BigDecimal("400.00"), "INR");
        Payment failPending = Payment.pendingWithProviderOrder(failOrder, "mock", "mock_order_fail", new BigDecimal("400.00"), "INR");
        ReflectionTestUtils.setField(failPending, "id", UUID.randomUUID());
        when(orderRepo.findDetailedById(failOrder.getId())).thenReturn(Optional.of(failOrder));
        when(orderRepo.findByIdForUpdate(failOrder.getId())).thenReturn(Optional.of(failOrder));
        when(payRepo.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(Optional.of(failPending));

        ResponseEntity<PaymentWebhookResponse> failResp = controller.simulate(
                failOrder.getId(), "failed", AuthenticatedUser.from(owner), new MockHttpServletRequest());
        assertThat(failResp.getBody().status()).isEqualTo("processed");
        assertThat(failPending.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failOrder.getStatus()).isEqualTo(OrderStatus.FAILED);
    }

    private static User user(UserRole role) {
        User u = new User(role.name().toLowerCase() + "-" + UUID.randomUUID() + "@tomato.local", "hash", role.name(), role);
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        return u;
    }

    private static Order pendingOrder(User customerUser, BigDecimal total, String currency) {
        Customer customer = new Customer(customerUser);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
        User owner = user(UserRole.RESTAURANT);
        Restaurant rest = Restaurant.active(owner, "slug-" + UUID.randomUUID(), "Test Rest", "Addr",
                "City", "520001", "IN", 16.5, 80.6, "Asia/Kolkata", (short) 20);
        ReflectionTestUtils.setField(rest, "id", UUID.randomUUID());
        Order order = Order.place("TL-SIM1", customer, rest, currency, total,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "Addr", "City", "520001", 16.5, 80.6, null, NOW);
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        return order;
    }
}
