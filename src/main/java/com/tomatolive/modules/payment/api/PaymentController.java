package com.tomatolive.modules.payment.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders/{id}/payment")
@Tag(name = "Payments", description = "Payment status lookup and provider initiation")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @GetMapping
    @Operation(summary = "Get current payment status for an order")
    public ResponseEntity<PaymentResponse> getPaymentStatus(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(paymentService.getOrderPaymentStatus(id, principal));
    }

    @GetMapping("/options")
    @Operation(summary = "Get public payment provider metadata and whether dev simulation is enabled")
    public ResponseEntity<PaymentService.PaymentOptions> getPaymentOptions(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(paymentService.getPaymentOptions(id, principal));
    }

    @PostMapping("/initiate")
    @Operation(summary = "Initiate payment via the configured payment provider adapter")
    public ResponseEntity<PaymentInitiationResult> initiatePayment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(paymentService.initiatePayment(id, principal, idempotencyKey));
    }
}
