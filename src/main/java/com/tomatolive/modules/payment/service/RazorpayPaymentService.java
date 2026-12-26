package com.tomatolive.modules.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.adapter.RazorpayPaymentProviderAdapter;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.api.dto.RazorpayVerifyRequest;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class RazorpayPaymentService {

    private static final Logger log = LoggerFactory.getLogger(RazorpayPaymentService.class);
    private static final String PROVIDER = RazorpayPaymentProviderAdapter.PROVIDER_NAME;

    private final RazorpaySignatureVerifier signatureVerifier;
    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final AuthorizationGuards authorizationGuards;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public RazorpayPaymentService(
            RazorpaySignatureVerifier signatureVerifier,
            OrderRepository orderRepository,
            OrderEventRepository orderEventRepository,
            PaymentRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            OutboxEventRepository outboxEventRepository,
            AuthorizationGuards authorizationGuards,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.signatureVerifier = signatureVerifier;
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.authorizationGuards = authorizationGuards;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional
    public PaymentResponse verifyCheckoutPayment(
            UUID orderId,
            RazorpayVerifyRequest request,
            AuthenticatedUser principal,
            String traceId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));
        authorizationGuards.assertCustomerOrderAccess(principal, order.getCustomer().getUser().getId());

        Payment payment = paymentRepository.findByProviderAndProviderOrderId(PROVIDER, request.razorpayOrderId().trim())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "No Razorpay payment record found for this order ID"));

        if (!payment.getOrder().getId().equals(order.getId())) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.ACCESS_DENIED,
                    "Razorpay order ID does not belong to this order");
        }

        // Verify authentic HMAC-SHA256 signature from Razorpay using server-side Key Secret.
        signatureVerifier.verifyCheckoutSignature(
                request.razorpayOrderId(), request.razorpayPaymentId(), request.razorpaySignature());

        Instant now = clock.instant();
        if (payment.getStatus() == PaymentStatus.CAPTURED) {
            return PaymentResponse.from(payment);
        }

        markCapturedAndConfirmOrder(order, payment, request.razorpayPaymentId().trim(),
                "Verified Razorpay checkout signature", traceId, now);
        return PaymentResponse.from(payment);
    }

    @Transactional
    public PaymentWebhookResponse processWebhook(
            String signatureHeader,
            String eventIdHeader,
            byte[] rawBody,
            String traceId) {
        signatureVerifier.verifyWebhookSignature(signatureHeader, rawBody);

        String rawJson = new String(rawBody, StandardCharsets.UTF_8);
        JsonNode root;
        try {
            root = objectMapper.readTree(rawJson);
        } catch (JsonProcessingException ex) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.WEBHOOK_PAYLOAD_INVALID,
                    "Malformed Razorpay webhook JSON payload");
        }

        String eventType = root.path("event").asText("");
        String providerEventId = (eventIdHeader != null && !eventIdHeader.isBlank())
                ? eventIdHeader.trim()
                : "rzp-" + sha256Hex(rawBody);

        Instant now = clock.instant();
        UUID webhookRowId = UUID.randomUUID();
        int inserted = webhookEventRepository.insertIfAbsent(
                webhookRowId, PROVIDER, providerEventId, eventType, rawJson, now);
        if (inserted == 0) {
            Optional<PaymentWebhookEvent> existing =
                    webhookEventRepository.findByProviderAndProviderEventId(PROVIDER, providerEventId);
            UUID orderId = existing.map(PaymentWebhookEvent::getPayment).map(p -> p.getOrder().getId()).orElse(null);
            UUID paymentId = existing.map(PaymentWebhookEvent::getPayment).map(Payment::getId).orElse(null);
            log.info("Duplicate Razorpay webhook ignored eventId={} traceId={}", providerEventId, traceId);
            return PaymentWebhookResponse.duplicate(providerEventId, orderId, paymentId);
        }

        PaymentWebhookEvent webhookEvent = webhookEventRepository.findById(webhookRowId)
                .orElseThrow(() -> new IllegalStateException("Inserted webhook event missing: " + webhookRowId));

        JsonNode paymentEntity = root.path("payload").path("payment").path("entity");
        JsonNode orderEntity = root.path("payload").path("order").path("entity");

        if ("payment.captured".equals(eventType) || "order.paid".equals(eventType)) {
            String rzOrderId = firstNonBlank(paymentEntity.path("order_id").asText(""), orderEntity.path("id").asText(""));
            String rzPaymentId = paymentEntity.path("id").asText(null);
            long amountSubunits = paymentEntity.path("amount").asLong(orderEntity.path("amount").asLong(-1L));
            String currency = firstNonBlank(paymentEntity.path("currency").asText(""), orderEntity.path("currency").asText(""));
            return handleCaptured(rzOrderId, rzPaymentId, amountSubunits, currency, webhookEvent, providerEventId, traceId, now);
        }

        if ("payment.failed".equals(eventType)) {
            String rzOrderId = paymentEntity.path("order_id").asText("");
            String rzPaymentId = paymentEntity.path("id").asText(null);
            long amountSubunits = paymentEntity.path("amount").asLong(-1L);
            String currency = paymentEntity.path("currency").asText("");
            String errorCode = paymentEntity.path("error_code").asText("PAYMENT_FAILED");
            String errorDescription = paymentEntity.path("error_description").asText("Payment failed at Razorpay");
            return handleFailed(rzOrderId, rzPaymentId, amountSubunits, currency, errorCode, errorDescription,
                    webhookEvent, providerEventId, traceId, now);
        }

        webhookEvent.markIgnored(now);
        return PaymentWebhookResponse.ignored(providerEventId, null);
    }

    private PaymentWebhookResponse handleCaptured(
            String rzOrderId,
            String rzPaymentId,
            long amountSubunits,
            String currency,
            PaymentWebhookEvent webhookEvent,
            String providerEventId,
            String traceId,
            Instant now) {
        Payment payment = loadPaymentByRazorpayOrder(rzOrderId);
        Order order = orderRepository.findByIdForUpdate(payment.getOrder().getId())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND, "Order not found"));

        validateSubunitsAndCurrency(amountSubunits, currency, order, payment);
        markCapturedAndConfirmOrder(order, payment, rzPaymentId,
                "Verified Razorpay webhook event " + providerEventId, traceId, now);
        webhookEvent.markProcessed(payment, now);
        return PaymentWebhookResponse.processed(providerEventId, order.getId(), payment.getId());
    }

    private PaymentWebhookResponse handleFailed(
            String rzOrderId,
            String rzPaymentId,
            long amountSubunits,
            String currency,
            String errorCode,
            String errorDescription,
            PaymentWebhookEvent webhookEvent,
            String providerEventId,
            String traceId,
            Instant now) {
        Payment payment = loadPaymentByRazorpayOrder(rzOrderId);
        Order order = orderRepository.findByIdForUpdate(payment.getOrder().getId())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND, "Order not found"));

        validateSubunitsAndCurrency(amountSubunits, currency, order, payment);
        if (payment.getStatus() != PaymentStatus.CAPTURED) {
            payment.markFailed(errorCode, errorDescription, now);
            OrderStatus previous = order.getStatus();
            order.markPaymentFailed(now, errorDescription);
            orderEventRepository.save(OrderEvent.systemEvent(
                    order, "PAYMENT_FAILED", previous.name(), order.getStatus().name(),
                    errorDescription, toJson(Map.of("provider", PROVIDER, "razorpayOrderId", rzOrderId)),
                    traceId, now));
            outboxEventRepository.save(OutboxEvent.pending(
                    "PAYMENT", payment.getId(), "payment.failed",
                    toJson(Map.of("orderId", order.getId().toString(), "provider", PROVIDER, "eventId", providerEventId)),
                    traceId,
                    now));
            publishStatusEvent(order);
        }
        webhookEvent.markProcessed(payment, now);
        return PaymentWebhookResponse.processed(providerEventId, order.getId(), payment.getId());
    }

    private void markCapturedAndConfirmOrder(
            Order order,
            Payment payment,
            String rzPaymentId,
            String reason,
            String traceId,
            Instant now) {
        payment.markCaptured(rzPaymentId, now);
        OrderStatus previous = order.getStatus();
        if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
            order.markConfirmed(now);
        }
        orderEventRepository.save(OrderEvent.systemEvent(
                order, "PAYMENT_SUCCEEDED", previous.name(), order.getStatus().name(),
                reason,
                toJson(Map.of(
                        "provider", PROVIDER,
                        "razorpayOrderId", String.valueOf(payment.getProviderOrderId()),
                        "razorpayPaymentId", String.valueOf(rzPaymentId))),
                traceId, now));
        outboxEventRepository.save(OutboxEvent.pending(
                "PAYMENT", payment.getId(), "payment.succeeded",
                toJson(Map.of(
                        "orderId", order.getId().toString(),
                        "paymentId", payment.getId().toString(),
                        "provider", PROVIDER)),
                traceId,
                now));
        publishStatusEvent(order);
    }

    private Payment loadPaymentByRazorpayOrder(String rzOrderId) {
        if (rzOrderId == null || rzOrderId.isBlank()) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.WEBHOOK_PAYLOAD_INVALID,
                    "Webhook payload is missing Razorpay order_id");
        }
        return paymentRepository.findByProviderAndProviderOrderId(PROVIDER, rzOrderId.trim())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Unknown Razorpay order_id in webhook payload"));
    }

    private static void validateSubunitsAndCurrency(long amountSubunits, String currency, Order order, Payment payment) {
        long expected = RazorpayPaymentProviderAdapter.toSubunits(order.getTotalAmount());
        if (amountSubunits != expected) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Webhook amount does not match persisted order total");
        }
        String expectedCurrency = order.getCurrency().trim();
        if (currency == null || !expectedCurrency.equalsIgnoreCase(currency.trim())) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_CURRENCY_MISMATCH,
                    "Webhook currency does not match order currency");
        }
        BigDecimal paymentExpected = payment.getAmount();
        if (RazorpayPaymentProviderAdapter.toSubunits(paymentExpected) != amountSubunits) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Webhook amount does not match payment record amount");
        }
    }

    private void publishStatusEvent(Order order) {
        UUID recipientUserId = order.getCustomer() != null && order.getCustomer().getUser() != null
                ? order.getCustomer().getUser().getId()
                : null;
        eventPublisher.publishEvent(new TrackingDomainEvents.OrderStatusChangedEvent(
                order.getId(), recipientUserId, order.getStatus()));
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b == null ? "" : b;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
