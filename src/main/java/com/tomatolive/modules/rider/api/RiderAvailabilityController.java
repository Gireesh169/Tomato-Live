package com.tomatolive.modules.rider.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.rider.api.dto.RiderAvailabilityRequest;
import com.tomatolive.modules.rider.api.dto.RiderAvailabilityResponse;
import com.tomatolive.modules.rider.service.RiderAvailabilityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Rider Availability", description = "Rider shift status management (ONLINE / OFFLINE / BUSY)")
public class RiderAvailabilityController {

    private final RiderAvailabilityService availabilityService;

    public RiderAvailabilityController(RiderAvailabilityService availabilityService) {
        this.availabilityService = availabilityService;
    }

    @GetMapping("/{id}/availability")
    @Operation(summary = "Get authenticated rider availability status")
    public ResponseEntity<RiderAvailabilityResponse> getAvailability(
            @PathVariable("id") UUID riderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(availabilityService.getAvailability(riderId, currentUser));
    }

    @PostMapping("/{id}/availability")
    @Operation(summary = "Update authenticated rider availability status")
    public ResponseEntity<RiderAvailabilityResponse> updateAvailability(
            @PathVariable("id") UUID riderId,
            @Valid @RequestBody RiderAvailabilityRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(availabilityService.updateAvailability(riderId, request, currentUser));
    }
}
