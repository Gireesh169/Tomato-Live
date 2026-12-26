package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Verifies payment webhook signatures formatted as:
 * {@code X-Signature: t=unix_timestamp,v1=hex_hmac_sha256}
 * over the signed payload {@code <timestamp>.<raw_request_bytes>}.
 */
@Component
public class WebhookSignatureVerifier {

    public static final String SIGNATURE_HEADER = "X-Signature";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final Pattern DIGITS_ONLY = Pattern.compile("^\\d+$");
    private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9a-fA-F]{64}$");

    private final byte[] secretBytes;
    private final long toleranceSeconds;
    private final Clock clock;

    public WebhookSignatureVerifier(PaymentWebhookProperties properties, Clock clock) {
        if (properties.secret() == null || properties.secret().isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must not be blank");
        }
        this.secretBytes = properties.secret().getBytes(StandardCharsets.UTF_8);
        this.toleranceSeconds = properties.timestampTolerance().toSeconds();
        this.clock = clock;
    }

    public void verify(String signatureHeader, byte[] rawBody) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw invalidSignature("Missing X-Signature header");
        }
        if (rawBody == null) {
            throw invalidSignature("Missing raw request body");
        }

        ParsedSignature parsed = parseHeader(signatureHeader);

        long nowEpochSeconds = clock.instant().getEpochSecond();
        long ageSeconds;
        try {
            ageSeconds = Math.abs(Math.subtractExact(nowEpochSeconds, parsed.timestamp()));
        } catch (ArithmeticException ex) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.WEBHOOK_TIMESTAMP_EXPIRED,
                    "Webhook timestamp is out of allowed tolerance");
        }

        if (ageSeconds > toleranceSeconds) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.WEBHOOK_TIMESTAMP_EXPIRED,
                    "Webhook timestamp is out of allowed tolerance");
        }

        byte[] expectedMac = computeHmac(secretBytes, parsed.timestampRaw(), rawBody);
        HexFormat hex = HexFormat.of();

        boolean matched = false;
        for (String candidateHex : parsed.v1Signatures()) {
            byte[] candidateBytes = hex.parseHex(candidateHex);
            // Constant-time comparison against every candidate v1 signature (supports secret rotation).
            if (MessageDigest.isEqual(expectedMac, candidateBytes)) {
                matched = true;
            }
        }

        if (!matched) {
            throw invalidSignature("Invalid webhook signature");
        }
    }

    public static byte[] computeHmac(byte[] secret, String timestampRaw, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret, HMAC_SHA256));
            mac.update(timestampRaw.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(rawBody);
            return mac.doFinal();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }

    public static String signHeader(String secret, long timestamp, byte[] rawBody) {
        String ts = Long.toString(timestamp);
        byte[] mac = computeHmac(secret.getBytes(StandardCharsets.UTF_8), ts, rawBody);
        return "t=" + ts + ",v1=" + HexFormat.of().formatHex(mac);
    }

    private ParsedSignature parseHeader(String header) {
        String timestampRaw = null;
        List<String> v1Signatures = new ArrayList<>();

        for (String part : header.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq <= 0 || eq == trimmed.length() - 1) {
                throw invalidSignature("Malformed X-Signature header");
            }
            String key = trimmed.substring(0, eq).trim();
            String value = trimmed.substring(eq + 1).trim();

            if ("t".equals(key)) {
                if (timestampRaw != null || !DIGITS_ONLY.matcher(value).matches()) {
                    throw invalidSignature("Invalid timestamp in X-Signature header");
                }
                timestampRaw = value;
            } else if ("v1".equals(key)) {
                if (!HEX_SHA256.matcher(value).matches()) {
                    throw invalidSignature("Invalid v1 signature format in X-Signature header");
                }
                v1Signatures.add(value);
            }
        }

        if (timestampRaw == null || v1Signatures.isEmpty()) {
            throw invalidSignature("X-Signature header must include t and v1 values");
        }

        long timestamp;
        try {
            timestamp = Long.parseLong(timestampRaw);
        } catch (NumberFormatException ex) {
            throw invalidSignature("Invalid timestamp in X-Signature header");
        }
        return new ParsedSignature(timestampRaw, timestamp, v1Signatures);
    }

    private static AppException invalidSignature(String message) {
        return new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_WEBHOOK_SIGNATURE, message);
    }

    private record ParsedSignature(String timestampRaw, long timestamp, List<String> v1Signatures) {
    }
}
