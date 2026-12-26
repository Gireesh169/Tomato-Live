package com.tomatolive.modules.rider.api.dto;

import com.tomatolive.modules.rider.domain.RiderAvailabilityStatus;
import jakarta.validation.constraints.NotNull;

public record RiderAvailabilityRequest(
        @NotNull(message = "status must not be null")
        RiderAvailabilityStatus status
) {
}
