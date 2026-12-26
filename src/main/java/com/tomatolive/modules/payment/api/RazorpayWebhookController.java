package com.tomatolive.modules.payment.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.service.RazorpayPaymentService;
import com.tomatolive.modules.payment.service.RazorpaySignatureVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

@RestController
@RequestMapping("/api/payments/webhooks")
@Tag(name = "Razorpay Webhooks", description = "Official Razorpay X-Razorpay-Signature webhook endpoint")
public class RazorpayWebhookController {

    private final RazorpayPaymentService razorpayPaymentService;
    private final PaymentWebhookProperties webhookProperties;

    public RazorpayWebhookController(
            RazorpayPaymentService razorpayPaymentService,
            PaymentWebhookProperties webhookProperties) {
        this.razorpayPaymentService = razorpayPaymentService;
        this.webhookProperties = webhookProperties;
    }

    @PostMapping(value = "/razorpay", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Receive and verify official Razorpay webhook events")
    @SecurityRequirements
    public ResponseEntity<PaymentWebhookResponse> handleRazorpayWebhook(
            HttpServletRequest request,
            @RequestHeader(name = RazorpaySignatureVerifier.WEBHOOK_SIGNATURE_HEADER, required = false) String signature,
            @RequestHeader(name = RazorpaySignatureVerifier.WEBHOOK_EVENT_ID_HEADER, required = false) String eventId)
            throws IOException {
        byte[] rawBody = readBoundedBody(request.getInputStream(), webhookProperties.maxBodyBytes());
        String traceId = TraceIdFilter.currentTraceId(request);
        return ResponseEntity.ok(razorpayPaymentService.processWebhook(signature, eventId, rawBody, traceId));
    }

    private static byte[] readBoundedBody(InputStream inputStream, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int read;
        while ((read = inputStream.read(chunk)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new AppException(HttpStatus.PAYLOAD_TOO_LARGE, ApiErrorCode.WEBHOOK_PAYLOAD_TOO_LARGE,
                        "Webhook payload exceeds maximum allowed size");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }
}
