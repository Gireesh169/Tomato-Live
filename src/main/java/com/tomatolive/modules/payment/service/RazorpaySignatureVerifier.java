package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.config.RazorpayProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Official Razorpay HMAC-SHA256 signature verification (distinct from the custom X-Signature challenge verifier).
 *
 * <ul>
 *   <li>Checkout verification: {@code HMAC-SHA256(key_secret, razorpay_order_id + "|" + razorpay_payment_id)}</li>
 *   <li>Webhook verification: {@code HMAC-SHA256(webhook_secret, exact_raw_request_body_bytes)}</li>
 * </ul>
 */
@Component
public class RazorpaySignatureVerifier {

    public static final String WEBHOOK_SIGNATURE_HEADER = "X-Razorpay-Signature";
    public static final String WEBHOOK_EVENT_ID_HEADER = "X-Razorpay-Event-Id";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final RazorpayProperties properties;

    public RazorpaySignatureVerifier(RazorpayProperties properties) {
        this.properties = properties;
    }

    public void verifyCheckoutSignature(String razorpayOrderId, String razorpayPaymentId, String signatureHex) {
        if (properties.keySecret() == null || properties.keySecret().isBlank()) {
            throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                    "Razorpay credentials are not configured");
        }
        if (isBlank(razorpayOrderId) || isBlank(razorpayPaymentId) || isBlank(signatureHex)) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_WEBHOOK_SIGNATURE,
                    "Missing Razorpay payment signature fields");
        }
        String payload = razorpayOrderId.trim() + "|" + razorpayPaymentId.trim();
        byte[] expected = computeHmac(properties.keySecret(), payload.getBytes(StandardCharsets.UTF_8));
        byte[] provided = decodeHex(signatureHex.trim());
        if (provided == null || !MessageDigest.isEqual(expected, provided)) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_WEBHOOK_SIGNATURE,
                    "Invalid Razorpay payment signature");
        }
    }

    public void verifyWebhookSignature(String signatureHeader, byte[] rawBody) {
        if (properties.webhookSecret() == null || properties.webhookSecret().isBlank()) {
            throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                    "Razorpay webhook secret is not configured");
        }
        if (isBlank(signatureHeader) || rawBody == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_WEBHOOK_SIGNATURE,
                    "Missing X-Razorpay-Signature header");
        }
        byte[] expected = computeHmac(properties.webhookSecret(), rawBody);
        byte[] provided = decodeHex(signatureHeader.trim());
        if (provided == null || !MessageDigest.isEqual(expected, provided)) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_WEBHOOK_SIGNATURE,
                    "Invalid Razorpay webhook signature");
        }
    }

    public static String signHex(String secret, byte[] payload) {
        return HexFormat.of().formatHex(computeHmac(secret, payload));
    }

    private static byte[] computeHmac(String secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", ex);
        }
    }

    private static byte[] decodeHex(String hex) {
        try {
            return HexFormat.of().parseHex(hex);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
