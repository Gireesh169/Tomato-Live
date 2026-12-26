package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.config.ProductionConfigValidator;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.MockPaymentProviderAdapter;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.adapter.PaymentRefundRequest;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MockPaymentProviderAdapterTest {

    private static final Instant NOW = Instant.parse("2026-12-26T18:00:00Z");

    private MockPaymentProviderAdapter mockAdapter;
    private OrderRepository orderRepository;
    private PaymentRepository paymentRepository;
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        mockAdapter = new MockPaymentProviderAdapter();
        orderRepository = mock(OrderRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        MockEnvironment env = new MockEnvironment().withProperty("app.payments.dev-simulation-enabled", "true");
        env.setActiveProfiles("api");
        paymentService = new PaymentService(orderRepository, paymentRepository, mockAdapter, env);
    }

    @Test
    void mockAdapterGeneratesUniquePendingOrderAndNeverMarksPaid() {
        assertThat(mockAdapter.providerName()).isEqualTo("mock");

        PaymentInitiationRequest req = new PaymentInitiationRequest(
                UUID.randomUUID(), new BigDecimal("620.00"), "inr", "idem-1");
        PaymentInitiationResult first = mockAdapter.createPaymentIntent(req);
        PaymentInitiationResult second = mockAdapter.createPaymentIntent(req);

        assertThat(first.provider()).isEqualTo("mock");
        assertThat(first.providerOrderId()).startsWith("mock_order_").isNotEqualTo(second.providerOrderId());
        assertThat(first.providerPaymentId()).isNull();
        assertThat(first.currency()).isEqualTo("INR");
        assertThat(first.status()).isEqualTo("PENDING");
    }

    @Test
    void mockAdapterRejectsNonPositiveAmountAndRefusesFakeRefunds() {
        assertThatThrownBy(() -> mockAdapter.createPaymentIntent(
                new PaymentInitiationRequest(UUID.randomUUID(), BigDecimal.ZERO, "INR", "idem-zero")))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.PAYMENT_AMOUNT_MISMATCH);

        assertThatThrownBy(() -> mockAdapter.refundPayment(
                new PaymentRefundRequest("mock_pay_1", new BigDecimal("100.00"), "INR", "test", "idem-refund-1")))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("status", HttpStatus.SERVICE_UNAVAILABLE)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.PAYMENT_NOT_CONFIGURED);
    }

    @Test
    void paymentServiceInitiatesPendingMockPaymentUsingBackendAmountAndReusesOnRetry() {
        User customerUser = user(UserRole.CUSTOMER);
        Order order = pendingOrder(customerUser, new BigDecimal("620.00"), "INR");
        when(orderRepository.findDetailedById(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(
                order.getId(), List.of(PaymentStatus.PENDING)))
                .thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentInitiationResult first = paymentService.initiatePayment(
                order.getId(), AuthenticatedUser.from(customerUser), "idem-mock-1");
        assertThat(first.provider()).isEqualTo("mock");
        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);

        ArgumentCaptor<Payment> savedCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(savedCaptor.capture());
        Payment savedPayment = savedCaptor.getValue();
        assertThat(savedPayment.getProvider()).isEqualTo("mock");
        assertThat(savedPayment.getProviderOrderId()).isEqualTo(first.providerOrderId());
        assertThat(savedPayment.getAmount()).isEqualByComparingTo("620.00");
        assertThat(savedPayment.getStatus()).isEqualTo(PaymentStatus.PENDING);

        // Retry reuses the existing PENDING payment record without creating another one
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(
                order.getId(), List.of(PaymentStatus.PENDING)))
                .thenReturn(Optional.of(savedPayment));
        PaymentInitiationResult retry = paymentService.initiatePayment(
                order.getId(), AuthenticatedUser.from(customerUser), "idem-mock-2");
        assertThat(retry.providerOrderId()).isEqualTo(first.providerOrderId());
        assertThat(retry.status()).isEqualTo("PENDING");
        verify(paymentRepository).save(any(Payment.class));
    }

    @Test
    void paymentServiceRejectsUnauthorizedCustomerInitiation() {
        User owner = user(UserRole.CUSTOMER);
        User otherCustomer = user(UserRole.CUSTOMER);
        Order order = pendingOrder(owner, new BigDecimal("250.00"), "INR");
        when(orderRepository.findDetailedById(order.getId())).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> paymentService.initiatePayment(
                order.getId(), AuthenticatedUser.from(otherCustomer), "idem-unauth"))
                .isInstanceOf(AppException.class)
                .hasFieldOrPropertyWithValue("code", ApiErrorCode.ACCESS_DENIED);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void productionValidatorRejectsMockProviderAndDevSimulationInProdAndStaging() {
        for (String profile : List.of("prod", "staging")) {
            MockEnvironment env = new MockEnvironment()
                    .withProperty("app.payments.webhook.provider", "mock")
                    .withProperty("app.payments.dev-simulation-enabled", "true");
            env.setActiveProfiles(profile);

            ProductionConfigValidator validator = new ProductionConfigValidator(
                    env, "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8", "whsec_valid_secret_value",
                    "Str0ngD!bPassw0rd!", "https://app.tomatolive.internal", false);

            assertThatThrownBy(validator::validate)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("PAYMENT_DEV_SIMULATION_ENABLED")
                    .hasMessageContaining("PAYMENT_PROVIDER_NAME");
        }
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
        Order order = Order.place("TL-MOCK1", customer, rest, currency, total,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "Addr", "City", "520001", 16.5, 80.6, null, NOW);
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        return order;
    }
}
