package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.adapter.PaymentProviderAdapter;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Payment status lookup and gateway initiation service.
 * Reuses existing PENDING provider orders on retry to prevent duplicate provider order creation.
 * Delegates initiation strictly to {@link PaymentProviderAdapter} and never marks an order paid during initiation.
 */
@Service
public class PaymentService {

    public record PaymentOptions(String provider, boolean devSimulationEnabled) {
    }

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentProviderAdapter providerAdapter;
    private final Environment environment;

    public PaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            PaymentProviderAdapter providerAdapter,
            Environment environment) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.providerAdapter = providerAdapter;
        this.environment = environment;
    }

    @Transactional(readOnly = true)
    public PaymentOptions getPaymentOptions(UUID orderId, AuthenticatedUser principal) {
        loadAuthorizedOrder(orderId, principal, false);
        boolean nonProd = environment != null && environment.acceptsProfiles(Profiles.of("!prod & !staging"));
        boolean simFlag = environment != null && Boolean.TRUE.equals(
                environment.getProperty("app.payments.dev-simulation-enabled", Boolean.class, false));
        boolean dedicatedDemoMode = environment != null
                && environment.getProperty("app.demo-mode", Boolean.class, false)
                && "demo".equalsIgnoreCase(providerAdapter.providerName());
        return new PaymentOptions(providerAdapter.providerName(), simFlag && (nonProd || dedicatedDemoMode));
    }

    @Transactional(readOnly = true)
    public PaymentResponse getOrderPaymentStatus(UUID orderId, AuthenticatedUser principal) {
        Order order = loadAuthorizedOrder(orderId, principal, false);
        Payment payment = paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .findFirst()
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "No payment record found for order"));
        return PaymentResponse.from(payment);
    }

    @Transactional
    public PaymentInitiationResult initiatePayment(UUID orderId, AuthenticatedUser principal, String idempotencyKey) {
        Order order = loadAuthorizedOrder(orderId, principal, true);
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.INVALID_ORDER_TRANSITION,
                    "Payment can only be initiated for orders in PENDING_PAYMENT status");
        }

        String provider = providerAdapter.providerName();
        String currency = order.getCurrency().trim();

        // Safe retry: reuse existing PENDING provider order instead of creating duplicate provider orders.
        Optional<Payment> existingPending = paymentRepository
                .findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(order.getId(), List.of(PaymentStatus.PENDING));
        if (existingPending.isPresent()) {
            Payment pending = existingPending.get();
            if (provider.equals(pending.getProvider())
                    && pending.getProviderOrderId() != null
                    && !pending.getProviderOrderId().isBlank()
                    && pending.getAmount().compareTo(order.getTotalAmount()) == 0
                    && currency.equalsIgnoreCase(pending.getCurrency().trim())) {
                return new PaymentInitiationResult(
                        provider,
                        pending.getProviderOrderId(),
                        pending.getProviderPaymentId(),
                        currency,
                        null,
                        pending.getStatus().name());
            }
        }

        PaymentInitiationRequest request = new PaymentInitiationRequest(
                order.getId(),
                order.getTotalAmount(),
                currency,
                idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : order.getId().toString());
        PaymentInitiationResult result = providerAdapter.createPaymentIntent(request);

        if (result.providerOrderId() != null && !result.providerOrderId().isBlank()) {
            Payment payment = Payment.pendingWithProviderOrder(
                    order,
                    result.provider(),
                    result.providerOrderId(),
                    order.getTotalAmount(),
                    currency);
            paymentRepository.save(payment);
        }
        return result;
    }

    private Order loadAuthorizedOrder(UUID orderId, AuthenticatedUser principal, boolean customerOnly) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        Order order = orderRepository.findDetailedById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));
        if (principal.role() == UserRole.ADMIN) {
            return order;
        }
        if (principal.role() == UserRole.CUSTOMER
                && order.getCustomer().getUser().getId().equals(principal.id())) {
            return order;
        }
        if (!customerOnly && principal.role() == UserRole.RESTAURANT
                && order.getRestaurant().getOwnerUser().getId().equals(principal.id())) {
            return order;
        }
        throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                "You are not authorized to access payment details for this order");
    }
}
