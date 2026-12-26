package com.tomatolive.modules.payment.api;

import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.payment.adapter.PaymentInitiationResult;
import com.tomatolive.modules.payment.api.dto.PaymentResponse;
import com.tomatolive.modules.payment.api.dto.RazorpayVerifyRequest;
import com.tomatolive.modules.payment.service.PaymentService;
import com.tomatolive.modules.payment.service.RazorpayPaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders/{id}/payment")
@Tag(name = "Payments", description = "Payment status lookup, provider initiation, and Razorpay verification")
public class PaymentController {

    private final PaymentService paymentService;
    private final RazorpayPaymentService razorpayPaymentService;

    public PaymentController(PaymentService paymentService, RazorpayPaymentService razorpayPaymentService) {
        this.paymentService = paymentService;
        this.razorpayPaymentService = razorpayPaymentService;
    }

    @GetMapping
    @Operation(summary = "Get current payment status for an order")
    public ResponseEntity<PaymentResponse> getPaymentStatus(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(paymentService.getOrderPaymentStatus(id, principal));
    }

    @PostMapping("/initiate")
    @Operation(summary = "Initiate payment via the configured payment provider adapter")
    public ResponseEntity<PaymentInitiationResult> initiatePayment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(paymentService.initiatePayment(id, principal, idempotencyKey));
    }

    @PostMapping("/razorpay/verify")
    @Operation(summary = "Verify Razorpay Checkout payment signature server-side")
    public ResponseEntity<PaymentResponse> verifyRazorpayPayment(
            @PathVariable UUID id,
            @Valid @RequestBody RazorpayVerifyRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(razorpayPaymentService.verifyCheckoutPayment(
                id, request, principal, TraceIdFilter.currentTraceId(httpRequest)));
    }
}
