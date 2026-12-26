package com.tomatolive.modules.maps.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.maps.model.GeocodingSuggestion;
import com.tomatolive.modules.maps.service.GeocodingProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/maps/geocode")
@Validated
@Tag(name = "Maps & Geocoding", description = "Authenticated proxy for address search and reverse geocoding")
public class GeocodingController {

    private final GeocodingProvider geocodingProvider;

    public GeocodingController(GeocodingProvider geocodingProvider) {
        this.geocodingProvider = geocodingProvider;
    }

    @GetMapping("/search")
    @Operation(summary = "Search delivery addresses (India-scoped by default)")
    public ResponseEntity<List<GeocodingSuggestion>> search(
            @RequestParam("q") @NotBlank @Size(min = 3, max = 200) String query,
            @RequestParam(value = "country", defaultValue = "in") @Size(min = 2, max = 2) String country,
            @RequestParam(value = "limit", defaultValue = "5") @Min(1) @Max(8) int limit) {
        return ResponseEntity.ok(geocodingProvider.search(query, country, limit));
    }

    @GetMapping("/reverse")
    @Operation(summary = "Reverse geocode latitude/longitude to a readable address")
    public ResponseEntity<GeocodingSuggestion> reverse(
            @RequestParam("lat") @DecimalMin("-90.0") @DecimalMax("90.0") double latitude,
            @RequestParam("lng") @DecimalMin("-180.0") @DecimalMax("180.0") double longitude) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Coordinates must be finite numbers");
        }
        return geocodingProvider.reverse(latitude, longitude)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
