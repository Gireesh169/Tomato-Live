package com.tomatolive.modules.payment.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.payment.config.RazorpayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Official Razorpay Orders API adapter (active only when RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET are set).
 * Never exposes Key Secret to callers or logs.
 */
@Component
@ConditionalOnExpression("!'${app.payments.razorpay.key-id:}'.isBlank() && !'${app.payments.razorpay.key-secret:}'.isBlank()")
public class RazorpayPaymentProviderAdapter implements PaymentProviderAdapter {

    private static final Logger log = LoggerFactory.getLogger(RazorpayPaymentProviderAdapter.class);
    public static final String PROVIDER_NAME = "razorpay";

    private final RazorpayProperties properties;
    private final RestClient restClient;

    public RazorpayPaymentProviderAdapter(RazorpayProperties properties) {
        this(properties, buildRestClient(properties));
    }

    public RazorpayPaymentProviderAdapter(RazorpayProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public PaymentInitiationResult createPaymentIntent(PaymentInitiationRequest request) {
        long amountSubunits = toSubunits(request.amount());
        String currency = request.currency().trim().toUpperCase();
        String receipt = buildReceipt(request.orderId().toString(), request.idempotencyKey());

        Map<String, Object> payload = Map.of(
                "amount", amountSubunits,
                "currency", currency,
                "receipt", receipt,
                "notes", Map.of("order_id", request.orderId().toString()));

        String basicAuth = "Basic " + Base64.getEncoder().encodeToString(
                (properties.keyId() + ":" + properties.keySecret()).getBytes(StandardCharsets.UTF_8));

        try {
            JsonNode response = restClient.post()
                    .uri(stripTrailingSlash(properties.apiBaseUrl()) + "/v1/orders")
                    .header(HttpHeaders.AUTHORIZATION, basicAuth)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);

            if (response == null || response.path("id").asText("").isBlank()) {
                throw new AppException(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER_ERROR",
                        "Razorpay did not return a valid order ID");
            }
            long returnedAmount = response.path("amount").asLong(-1L);
            String returnedCurrency = response.path("currency").asText("");
            if (returnedAmount != amountSubunits || !currency.equalsIgnoreCase(returnedCurrency)) {
                log.warn("Razorpay order response mismatch orderId={} expectedAmount={} returnedAmount={}",
                        request.orderId(), amountSubunits, returnedAmount);
                throw new AppException(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER_ERROR",
                        "Razorpay order response amount or currency mismatch");
            }

            String razorpayOrderId = response.path("id").asText();
            String status = response.path("status").asText("created");
            return PaymentInitiationResult.forRazorpay(
                    razorpayOrderId,
                    properties.keyId(),
                    amountSubunits,
                    currency,
                    status);
        } catch (RestClientException ex) {
            log.warn("Razorpay order creation failed orderId={} errorType={}",
                    request.orderId(), ex.getClass().getSimpleName());
            throw new AppException(HttpStatus.BAD_GATEWAY, "PAYMENT_PROVIDER_ERROR",
                    "Unable to initiate Razorpay payment order right now. Please try again.");
        }
    }

    @Override
    public PaymentRefundResult refundPayment(PaymentRefundRequest request) {
        throw new AppException(HttpStatus.SERVICE_UNAVAILABLE, ApiErrorCode.PAYMENT_NOT_CONFIGURED,
                "Automated Razorpay refunds are not enabled yet");
    }

    /**
     * Converts decimal currency amounts (e.g. INR 620.50) into exact smallest units (62050 paise).
     * Rejects zero/negative amounts or sub-paisa precision.
     */
    public static long toSubunits(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount must be strictly positive");
        }
        try {
            return amount.multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.UNNECESSARY)
                    .longValueExact();
        } catch (ArithmeticException ex) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.PAYMENT_AMOUNT_MISMATCH,
                    "Payment amount has unsupported fractional precision");
        }
    }

    private static String buildReceipt(String orderId, String idempotencyKey) {
        String source = (idempotencyKey != null && !idempotencyKey.isBlank()) ? idempotencyKey.trim() : orderId;
        // Razorpay receipt max length is 40 characters.
        return source.length() <= 40 ? source : source.substring(0, 40);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static RestClient buildRestClient(RazorpayProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));
        return RestClient.builder().requestFactory(factory).build();
    }
}
