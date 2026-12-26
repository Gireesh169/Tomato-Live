package com.tomatolive.modules.payment.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentWebhookPayload(
        @NotBlank(message = "id must not be blank")
        @Size(max = 191, message = "id must be at most 191 characters")
        String id,

        @NotBlank(message = "type must not be blank")
        @Size(max = 120, message = "type must be at most 120 characters")
        String type,

        @NotNull(message = "data must not be null")
        @Valid
        WebhookData data
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebhookData(
            @JsonProperty("order_id")
            @NotNull(message = "data.order_id must not be null")
            UUID orderId,

            @NotNull(message = "data.amount must not be null")
            @DecimalMin(value = "0.01", message = "data.amount must be greater than zero")
            BigDecimal amount,

            @Size(min = 3, max = 3, message = "data.currency must be a 3-letter ISO code")
            String currency,

            @JsonProperty("payment_id")
            @Size(max = 191, message = "data.payment_id must be at most 191 characters")
            String paymentId,

            @JsonProperty("failure_code")
            @Size(max = 100, message = "data.failure_code must be at most 100 characters")
            String failureCode,

            @JsonProperty("failure_message")
            @Size(max = 500, message = "data.failure_message must be at most 500 characters")
            String failureMessage
    ) {
    }
}
