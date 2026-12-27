package com.tomatolive.modules.payment.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.DemoPaymentSimulationCondition;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.service.PaymentWebhookService;
import com.tomatolive.modules.payment.service.WebhookSignatureVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

/**
 * Opt-in demo/local signed payment webhook simulator.
 *
 * <p>Disabled by default. Production registration requires the explicit APP_DEMO_MODE and PAYMENT_DEV_SIMULATION_ENABLED flags; production configuration validation also requires the dedicated {@code demo} provider.
 * Still routes through the full HMAC-SHA256 {@link PaymentWebhookService#processWebhook}
 * verification, timestamp tolerance, replay prevention, amount check, and transactional outbox.
 */
@RestController
@Conditional(DemoPaymentSimulationCondition.class)
@RequestMapping("/api/dev/payments")
@Tag(name = "Demo Payment Simulator", description = "Explicitly enabled demo-only signed webhook trigger")
public class DevPaymentWebhookController {

    private final OrderRepository orderRepository;
    private final AuthorizationGuards authorizationGuards;
    private final PaymentWebhookProperties webhookProperties;
    private final PaymentWebhookService paymentWebhookService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public DevPaymentWebhookController(
            OrderRepository orderRepository,
            AuthorizationGuards authorizationGuards,
            PaymentWebhookProperties webhookProperties,
            PaymentWebhookService paymentWebhookService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.authorizationGuards = authorizationGuards;
        this.webhookProperties = webhookProperties;
        this.paymentWebhookService = paymentWebhookService;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @PostMapping("/{orderId}/simulate")
    @Operation(summary = "Simulate a payment outcome through the signed webhook pipeline in local dev or isolated demo mode")
    public ResponseEntity<PaymentWebhookResponse> simulate(
            @PathVariable UUID orderId,
            @RequestParam(name = "outcome", defaultValue = "succeeded") String outcome,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest request) throws JsonProcessingException {
        Order order = orderRepository.findDetailedById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));
        authorizationGuards.assertCustomerOrderAccess(currentUser, order.getCustomer().getUser().getId());

        String eventType;
        if ("succeeded".equalsIgnoreCase(outcome)) {
            eventType = "payment.succeeded";
        } else if ("failed".equalsIgnoreCase(outcome)) {
            eventType = "payment.failed";
        } else {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "outcome must be 'succeeded' or 'failed'");
        }
        Map<String, Object> bodyMap = Map.of(
                "id", "dev-evt-" + UUID.randomUUID(),
                "type", eventType,
                "data", Map.of(
                        "order_id", order.getId().toString(),
                        "amount", order.getTotalAmount(),
                        "currency", order.getCurrency().trim()));
        byte[] rawBody = objectMapper.writeValueAsString(bodyMap).getBytes(StandardCharsets.UTF_8);
        String signature = WebhookSignatureVerifier.signHeader(
                webhookProperties.secret(), clock.instant().getEpochSecond(), rawBody);
        return ResponseEntity.ok(paymentWebhookService.processWebhook(
                signature, rawBody, TraceIdFilter.currentTraceId(request)));
    }
}
