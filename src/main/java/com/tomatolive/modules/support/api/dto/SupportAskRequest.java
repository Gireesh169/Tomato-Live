package com.tomatolive.modules.support.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record SupportAskRequest(
        @NotNull(message = "orderId must not be null")
        UUID orderId,

        @NotBlank(message = "question must not be blank")
        @Size(min = 3, max = 500, message = "question must be between 3 and 500 characters")
        String question
) {
}
