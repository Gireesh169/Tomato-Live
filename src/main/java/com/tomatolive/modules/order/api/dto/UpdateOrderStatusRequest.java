package com.tomatolive.modules.order.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateOrderStatusRequest(
        @NotBlank(message = "must not be blank")
        String status,

        @Size(max = 500)
        String reason
) {
}
