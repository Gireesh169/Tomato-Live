package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.PaymentInitiationRequest;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.adapter.PaymentProviderAdapter;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Payment status lookup and gateway initiation service.
 * Delegates charging strictly to {@link PaymentProviderAdapter} and never fabricates payment success.
 */
@Service
public class PaymentService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentProviderAdapter providerAdapter;

    public PaymentService(
            OrderRepository orderRepository,
            PaymentRepository paymentRepository,
            PaymentProviderAdapter providerAdapter) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.providerAdapter = providerAdapter;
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
        PaymentInitiationRequest request = new PaymentInitiationRequest(
                order.getId(),
                order.getTotalAmount(),
                order.getCurrency().trim(),
                idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : order.getId().toString());
        return providerAdapter.createPaymentIntent(request);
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
