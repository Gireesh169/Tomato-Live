package com.tomatolive.modules.rider.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.rider.api.dto.RiderLocationUpdateRequest;
import com.tomatolive.modules.rider.api.dto.RiderLocationUpdateResponse;
import com.tomatolive.modules.rider.service.RiderLocationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Rider Location", description = "High-performance live GPS ingestion backed by Redis GEO")
public class RiderLocationController {

    private final RiderLocationService locationService;

    public RiderLocationController(RiderLocationService locationService) {
        this.locationService = locationService;
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Ingest an authenticated rider's live GPS location update")
    public ResponseEntity<RiderLocationUpdateResponse> updateLocation(
            @PathVariable("id") UUID riderId,
            @Valid @RequestBody RiderLocationUpdateRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(locationService.ingestLocation(riderId, request, currentUser));
    }
}
