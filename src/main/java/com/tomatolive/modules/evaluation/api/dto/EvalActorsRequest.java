package com.tomatolive.modules.evaluation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record EvalActorsRequest(
        @Min(value = 0, message = "riders must be >= 0")
        @Max(value = 500, message = "riders must be <= 500")
        int riders,

        @Min(value = 0, message = "restaurants must be >= 0")
        @Max(value = 100, message = "restaurants must be <= 100")
        int restaurants,

        @Min(value = 0, message = "customers must be >= 0")
        @Max(value = 500, message = "customers must be <= 500")
        int customers,

        @NotNull(message = "near must not be null")
        @Valid
        GeoPoint near,

        @JsonProperty("rider_capacity")
        @Min(value = 1, message = "rider_capacity must be >= 1")
        @Max(value = 10, message = "rider_capacity must be <= 10")
        int riderCapacity
) {
    public record GeoPoint(
            @NotNull(message = "near.lat must not be null")
            @DecimalMin(value = "-90.0", message = "near.lat must be >= -90.0")
            @DecimalMax(value = "90.0", message = "near.lat must be <= 90.0")
            Double lat,

            @NotNull(message = "near.lng must not be null")
            @DecimalMin(value = "-180.0", message = "near.lng must be >= -180.0")
            @DecimalMax(value = "180.0", message = "near.lng must be <= 180.0")
            Double lng
    ) {
    }
}
