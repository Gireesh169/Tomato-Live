package com.tomatolive.modules.rider.api;

import com.tomatolive.modules.rider.api.dto.AdminCreateRiderRequest;
import com.tomatolive.modules.rider.api.dto.AdminRiderResponse;
import com.tomatolive.modules.rider.service.AdminRiderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/admin/riders")
@Tag(name = "Admin Riders", description = "Administrator-managed rider onboarding")
public class AdminRiderController {
    private final AdminRiderService riderService;
    public AdminRiderController(AdminRiderService riderService) { this.riderService = riderService; }

    @GetMapping
    @Operation(summary = "List rider accounts")
    public ResponseEntity<List<AdminRiderResponse>> listRiders() {
        return ResponseEntity.ok(riderService.listRiders());
    }

    @PostMapping
    @Operation(summary = "Create a rider login and linked rider profile")
    public ResponseEntity<AdminRiderResponse> createRider(@Valid @RequestBody AdminCreateRiderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(riderService.createRider(request));
    }
}