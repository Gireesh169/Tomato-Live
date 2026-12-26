package com.tomatolive.modules.auth.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RefreshTokenRequest(
        @NotBlank(message = "must not be blank")
        @Size(max = 512, message = "must be at most 512 characters")
        String refreshToken
) {
}
