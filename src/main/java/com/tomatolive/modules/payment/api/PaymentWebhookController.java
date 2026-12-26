package com.tomatolive.modules.payment.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.api.dto.PaymentWebhookResponse;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.service.PaymentWebhookService;
import com.tomatolive.modules.payment.service.WebhookSignatureVerifier;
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
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "Signed payment provider webhooks")
public class PaymentWebhookController {

    private final PaymentWebhookService webhookService;
    private final PaymentWebhookProperties properties;

    public PaymentWebhookController(
            PaymentWebhookService webhookService,
            PaymentWebhookProperties properties) {
        this.webhookService = webhookService;
        this.properties = properties;
    }

    /**
     * Reads exact raw HTTP bytes directly from the request stream so HMAC-SHA256 verification
     * runs BEFORE any JSON parsing, whitespace normalization, or number formatting occurs.
     */
    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Receive and verify signed payment webhook events")
    @SecurityRequirements
    public ResponseEntity<PaymentWebhookResponse> handleWebhook(
            HttpServletRequest request,
            @RequestHeader(name = WebhookSignatureVerifier.SIGNATURE_HEADER, required = false) String signatureHeader)
            throws IOException {
        byte[] rawBody = readBoundedBody(request.getInputStream(), properties.maxBodyBytes());
        String traceId = TraceIdFilter.currentTraceId(request);
        PaymentWebhookResponse response = webhookService.processWebhook(signatureHeader, rawBody, traceId);
        return ResponseEntity.ok(response);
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
