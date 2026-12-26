package com.tomatolive.modules.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookPayload;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.domain.PaymentWebhookEvent;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.repository.PaymentWebhookEventRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);
    private static final String EVENT_PAYMENT_SUCCEEDED = "payment.succeeded";
    private static final String EVENT_PAYMENT_FAILED = "payment.failed";
    private static final List<PaymentStatus> REUSABLE_PAYMENT_STATUSES =
            List.of(PaymentStatus.PENDING, PaymentStatus.AUTHORIZED, PaymentStatus.CAPTURED);

    private final WebhookSignatureVerifier signatureVerifier;
    private final PaymentWebhookProperties properties;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public PaymentWebhookService(
            WebhookSignatureVerifier signatureVerifier,
            PaymentWebhookProperties properties,
            ObjectMapper objectMapper,
            Validator validator,
            OrderRepository orderRepository,
            OrderEventRepository orderEventRepository,
            PaymentRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            OutboxEventRepository outboxEventRepository,
            ApplicationEventPublisher eventPublisher,
            Clock clock) {
        this.signatureVerifier = signatureVerifier;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    @Transactional
    public PaymentWebhookResponse processWebhook(String signatureHeader, byte[] rawBody, String traceId) {
        // 1. Verify HMAC-SHA256 signature & timestamp tolerance on exact raw bytes BEFORE parsing JSON.
        signatureVerifier.verify(signatureHeader, rawBody);

        // 2. Parse & validate JSON payload strictly from those verified raw bytes.
        String rawJson = new String(rawBody, StandardCharsets.UTF_8);
        PaymentWebhookPayload payload = parseAndValidate(rawJson);

        Instant now = clock.instant();
        String provider = properties.provider();
        String providerEventId = payload.id().trim();

        // 3. Atomic replay/duplicate guard via unique (provider, provider_event_id) ON CONFLICT DO NOTHING.
        UUID webhookRowId = UUID.randomUUID();
        int inserted = webhookEventRepository.insertIfAbsent(
                webhookRowId, provider, providerEventId, payload.type(), rawJson, now);

        if (inserted == 0) {
            Optional<PaymentWebhookEvent> existing =
                    webhookEventRepository.findByProviderAndProviderEventId(provider, providerEventId);
            UUID existingPaymentId = existing.map(PaymentWebhookEvent::getPayment).map(Payment::getId).orElse(null);
            log.info("Duplicate payment webhook ignored provider={} eventId={} traceId={}",
                    provider, providerEventId, traceId);
            return PaymentWebhookResponse.duplicate(providerEventId, payload.data().orderId(), existingPaymentId);
        }

        PaymentWebhookEvent webhookEvent = webhookEventRepository.findById(webhookRowId)
                .orElseThrow(() -> new IllegalStateException("Inserted webhook event missing: " + webhookRowId));

        return switch (payload.type()) {
            case EVENT_PAYMENT_SUCCEEDED -> handlePaymentSucceeded(provider, payload, webhookEvent, traceId, now);
            case EVENT_PAYMENT_FAILED -> handlePaymentFailed(provider, payload, webhookEvent, traceId, now);
            default -> {
                webhookEvent.markIgnored(now);
                log.info("Ignored unsupported payment webhook type={} eventId={} traceId={}",
                        payload.type(), providerEventId, traceId);
                yield PaymentWebhookResponse.ignored(providerEventId, payload.data().orderId());
            }
        };
    }

    private PaymentWebhookResponse handlePaymentSucceeded(
            String provider,
            PaymentWebhookPayload payload,
            PaymentWebhookEvent webhookEvent,
            String traceId,
            Instant now) {
        PaymentWebhookPayload.WebhookData data = payload.data();
        Order order = lockOrderOrThrow(data.orderId());

        String expectedCurrency = normalizeCurrency(order.getCurrency());
        validateAmountAndCurrency(data.amount(), order.getTotalAmount(), data.currency(), expectedCurrency,
                payload.id(), order.getId(), traceId);

        Payment payment = resolvePayment(order, provider, data.paymentId(), REUSABLE_PAYMENT_STATUSES)
                .orElse(null);

        if (payment != null) {
            validateAmountAndCurrency(data.amount(), payment.getAmount(), data.currency(),
                    normalizeCurrency(payment.getCurrency()), payload.id(), order.getId(), traceId);
            payment.markCaptured(data.paymentId(), now);
        } else {
            payment = paymentRepository.save(Payment.captured(
                    order, provider, data.paymentId(), data.amount(), expectedCurrency, now));
        }

        OrderStatus previousStatus = order.getStatus();
        if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
            order.markConfirmed(now);
        }

        recordOrderAuditEvent(order, "PAYMENT_SUCCEEDED", previousStatus, order.getStatus(),
                "Verified provider webhook payment.succeeded",
                buildMetadata(provider, payload.id(), payment, data.amount(), expectedCurrency, traceId),
                traceId, now);

        publishOutboxEvent(order, payment, EVENT_PAYMENT_SUCCEEDED, provider, payload.id(),
                data.amount(), expectedCurrency, traceId, now);

        webhookEvent.markProcessed(payment, now);
        publishOrderStatusNotification(order);
        return PaymentWebhookResponse.processed(payload.id(), order.getId(), payment.getId());
    }

    private PaymentWebhookResponse handlePaymentFailed(
            String provider,
            PaymentWebhookPayload payload,
            PaymentWebhookEvent webhookEvent,
            String traceId,
            Instant now) {
        PaymentWebhookPayload.WebhookData data = payload.data();
        Order order = lockOrderOrThrow(data.orderId());

        String expectedCurrency = normalizeCurrency(order.getCurrency());
        validateAmountAndCurrency(data.amount(), order.getTotalAmount(), data.currency(), expectedCurrency,
                payload.id(), order.getId(), traceId);

        Payment payment = resolvePayment(order, provider, data.paymentId(), REUSABLE_PAYMENT_STATUSES)
                .orElse(null);

        String failureCode = data.failureCode() != null ? data.failureCode() : "PAYMENT_FAILED";
        String failureMessage = data.failureMessage() != null ? data.failureMessage() : "Payment failed at provider";

        if (payment != null) {
            validateAmountAndCurrency(data.amount(), payment.getAmount(), data.currency(),
                    normalizeCurrency(payment.getCurrency()), payload.id(), order.getId(), traceId);
            payment.markFailed(failureCode, failureMessage, now);
        } else {
            payment = paymentRepository.save(Payment.failed(
                    order, provider, data.paymentId(), data.amount(), expectedCurrency,
                    failureCode, failureMessage, now));
        }

        OrderStatus previousStatus = order.getStatus();
        order.markPaymentFailed(now, failureMessage);

        recordOrderAuditEvent(order, "PAYMENT_FAILED", previousStatus, order.getStatus(),
                failureMessage,
                buildMetadata(provider, payload.id(), payment, data.amount(), expectedCurrency, traceId),
                traceId, now);

        publishOutboxEvent(order, payment, EVENT_PAYMENT_FAILED, provider, payload.id(),
                data.amount(), expectedCurrency, traceId, now);

        webhookEvent.markProcessed(payment, now);
        publishOrderStatusNotification(order);
        return PaymentWebhookResponse.processed(payload.id(), order.getId(), payment.getId());
    }

    private void publishOrderStatusNotification(Order order) {
        UUID recipientUserId = order.getCustomer() != null && order.getCustomer().getUser() != null
                ? order.getCustomer().getUser().getId()
                : null;
        eventPublisher.publishEvent(new TrackingDomainEvents.OrderStatusChangedEvent(
                order.getId(), recipientUserId, order.getStatus()));
    }

    private Order lockOrderOrThrow(UUID orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found for payment webhook"));
    }

    private Optional<Payment> resolvePayment(
            Order order, String provider, String providerPaymentId, List<PaymentStatus> statuses) {
        if (providerPaymentId != null && !providerPaymentId.isBlank()) {
            Optional<Payment> byProviderId =
                    paymentRepository.findByProviderAndProviderPaymentId(provider, providerPaymentId);
            if (byProviderId.isPresent()) {
                return byProviderId;
            }
        }
        return paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(order.getId(), statuses);
    }

    private void validateAmountAndCurrency(
            BigDecimal receivedAmount,
            BigDecimal expectedAmount,
            String receivedCurrency,
            String expectedCurrency,
            String eventId,
            UUID orderId,
            String traceId) {
        if (receivedAmount == null || receivedAmount.compareTo(expectedAmount) != 0) {
            log.warn("Payment amount mismatch eventId={} orderId={} traceId={} received={} expected={}",
                    eventId, orderId, traceId, receivedAmount, expectedAmount);
            throw new AppException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount does not match order total");
        }
        if (receivedCurrency != null && !receivedCurrency.isBlank()) {
            String normalized = normalizeCurrency(receivedCurrency);
            if (!normalized.equals(expectedCurrency)) {
                log.warn("Payment currency mismatch eventId={} orderId={} traceId={} received={} expected={}",
                        eventId, orderId, traceId, normalized, expectedCurrency);
                throw new AppException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.PAYMENT_CURRENCY_MISMATCH,
                        "Payment currency does not match order currency");
            }
        }
    }

    private void recordOrderAuditEvent(
            Order order,
            String eventType,
            OrderStatus fromStatus,
            OrderStatus toStatus,
            String reason,
            Map<String, Object> metadata,
            String traceId,
            Instant now) {
        orderEventRepository.save(OrderEvent.systemEvent(
                order,
                eventType,
                fromStatus != null ? fromStatus.name() : null,
                toStatus != null ? toStatus.name() : null,
                reason,
                toJson(metadata),
                traceId,
                now));
    }

    private void publishOutboxEvent(
            Order order,
            Payment payment,
            String eventType,
            String provider,
            String providerEventId,
            BigDecimal amount,
            String currency,
            String traceId,
            Instant now) {
        Map<String, Object> outboxPayload = buildMetadata(provider, providerEventId, payment, amount, currency, traceId);
        outboxPayload.put("orderId", order.getId().toString());
        outboxPayload.put("orderStatus", order.getStatus().name());
        outboxPayload.put("occurredAt", now.toString());

        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("traceId", traceId);
        headers.put("provider", provider);
        headers.put("providerEventId", providerEventId);

        outboxEventRepository.save(OutboxEvent.pending(
                "ORDER",
                order.getId(),
                eventType,
                toJson(outboxPayload),
                toJson(headers),
                now));
    }

    private Map<String, Object> buildMetadata(
            String provider,
            String providerEventId,
            Payment payment,
            BigDecimal amount,
            String currency,
            String traceId) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("provider", provider);
        map.put("providerEventId", providerEventId);
        map.put("paymentId", payment.getId() != null ? payment.getId().toString() : null);
        map.put("providerPaymentId", payment.getProviderPaymentId());
        map.put("paymentStatus", payment.getStatus().name());
        map.put("amount", amount.toPlainString());
        map.put("currency", currency);
        map.put("traceId", traceId);
        return map;
    }

    private PaymentWebhookPayload parseAndValidate(String rawJson) {
        PaymentWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawJson, PaymentWebhookPayload.class);
        } catch (JsonProcessingException ex) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.WEBHOOK_PAYLOAD_INVALID,
                    "Invalid payment webhook JSON payload", ex);
        }

        Set<ConstraintViolation<PaymentWebhookPayload>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining("; "));
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.WEBHOOK_PAYLOAD_INVALID, message);
        }
        return payload;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize webhook event metadata", ex);
        }
    }

    private static String normalizeCurrency(String currency) {
        return currency.trim().toUpperCase(Locale.ROOT);
    }
}
