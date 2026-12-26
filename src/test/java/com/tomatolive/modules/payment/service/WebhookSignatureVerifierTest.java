package com.tomatolive.modules.payment.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookSignatureVerifierTest {

    private static final String TEST_SECRET = "unit-test-webhook-signing-secret-do-not-use-in-prod";
    private static final Instant NOW = Instant.parse("2026-12-25T09:00:00Z");

    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
            new PaymentWebhookProperties(TEST_SECRET, "default", Duration.ofMinutes(5), 1048576),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsValidSignatureOverExactRawBytes() {
        byte[] rawBody = "{  \"id\": \"evt_1\", \"type\": \"payment.succeeded\", \"data\": { \"amount\": 100.00 } }"
                .getBytes(StandardCharsets.UTF_8);
        String header = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), rawBody);

        assertThatCode(() -> verifier.verify(header, rawBody)).doesNotThrowAnyException();
    }

    @Test
    void rejectsInvalidSignature() {
        byte[] rawBody = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
        String header = WebhookSignatureVerifier.signHeader("wrong-secret", NOW.getEpochSecond(), rawBody);

        assertThatThrownBy(() -> verifier.verify(header, rawBody))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.INVALID_WEBHOOK_SIGNATURE);
                });
    }

    @Test
    void rejectsModifiedRawBodyEvenIfSemanticallyIdenticalJson() {
        byte[] signedBody = "{\"id\":\"evt_1\",\"amount\":100.00}".getBytes(StandardCharsets.UTF_8);
        byte[] modifiedBody = "{\"id\":\"evt_1\", \"amount\":100.00}".getBytes(StandardCharsets.UTF_8);
        String header = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), signedBody);

        assertThatThrownBy(() -> verifier.verify(header, modifiedBody))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode())
                        .isEqualTo(ApiErrorCode.INVALID_WEBHOOK_SIGNATURE));
    }

    @Test
    void rejectsExpiredPastAndFutureTimestamps() {
        byte[] rawBody = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);

        String expiredHeader = WebhookSignatureVerifier.signHeader(
                TEST_SECRET, NOW.minusSeconds(301).getEpochSecond(), rawBody);
        assertThatThrownBy(() -> verifier.verify(expiredHeader, rawBody))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode())
                        .isEqualTo(ApiErrorCode.WEBHOOK_TIMESTAMP_EXPIRED));

        String futureHeader = WebhookSignatureVerifier.signHeader(
                TEST_SECRET, NOW.plusSeconds(301).getEpochSecond(), rawBody);
        assertThatThrownBy(() -> verifier.verify(futureHeader, rawBody))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode())
                        .isEqualTo(ApiErrorCode.WEBHOOK_TIMESTAMP_EXPIRED));
    }

    @Test
    void acceptsMatchingSignatureDuringSecretRotationAndRejectsMalformedHeader() {
        byte[] rawBody = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
        String oldSig = WebhookSignatureVerifier.signHeader("old-secret", NOW.getEpochSecond(), rawBody).split(",")[1];
        String newSig = WebhookSignatureVerifier.signHeader(TEST_SECRET, NOW.getEpochSecond(), rawBody).split(",")[1];
        String rotatedHeader = "t=" + NOW.getEpochSecond() + "," + oldSig + "," + newSig;

        assertThatCode(() -> verifier.verify(rotatedHeader, rawBody)).doesNotThrowAnyException();

        assertThatThrownBy(() -> verifier.verify("v1=nothex", rawBody))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode())
                        .isEqualTo(ApiErrorCode.INVALID_WEBHOOK_SIGNATURE));
    }

    @Test
    void failsFastWhenSecretIsBlank() {
        assertThatThrownBy(() -> new WebhookSignatureVerifier(
                new PaymentWebhookProperties("   ", "default", Duration.ofMinutes(5), 1048576),
                Clock.fixed(NOW, ZoneOffset.UTC)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PAYMENT_WEBHOOK_SECRET");
    }
}
