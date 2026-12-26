package com.tomatolive.modules.rider.api.dto;

import com.tomatolive.modules.rider.domain.VehicleType;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AdminCreateRiderRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 72)
        @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).+$",
                message = "must contain uppercase, lowercase, and a digit")
        String temporaryPassword,
        @NotBlank @Size(min = 2, max = 150) String fullName,
        @NotBlank @Size(min = 7, max = 32)
        @Pattern(regexp = "^[+0-9() .-]+$") String phone,
        @NotNull VehicleType vehicleType,
        @Size(max = 32) String vehiclePlate,
        @Min(1) @Max(5) short maxConcurrentOrders
) {
}