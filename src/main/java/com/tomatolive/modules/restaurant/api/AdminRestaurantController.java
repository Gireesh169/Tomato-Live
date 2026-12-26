package com.tomatolive.modules.restaurant.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantRequest;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantResponse;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantStatusRequest;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import com.tomatolive.modules.restaurant.service.RestaurantManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/restaurants")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin Restaurants", description = "ADMIN-only restaurant creation, editing, search, and activation")
public class AdminRestaurantController {

    private final RestaurantManagementService managementService;

    public AdminRestaurantController(RestaurantManagementService managementService) {
        this.managementService = managementService;
    }

    @GetMapping
    @Operation(summary = "List and search all restaurants (including inactive)")
    public ResponseEntity<List<AdminRestaurantResponse>> listAll(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "status", required = false) RestaurantStatus status) {
        return ResponseEntity.ok(managementService.listAll(query, status));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get restaurant details (including inactive)")
    public ResponseEntity<AdminRestaurantResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(managementService.getById(id));
    }

    @PostMapping
    @Operation(summary = "Create a new restaurant")
    public ResponseEntity<AdminRestaurantResponse> create(
            @Valid @RequestBody AdminRestaurantRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(managementService.createRestaurant(request, admin));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update restaurant information")
    public ResponseEntity<AdminRestaurantResponse> update(
            @PathVariable UUID id,
            @Valid @RequestBody AdminRestaurantRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin) {
        return ResponseEntity.ok(managementService.updateRestaurant(id, request, admin));
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "Activate, pause, suspend, or close a restaurant")
    public ResponseEntity<AdminRestaurantResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody AdminRestaurantStatusRequest request,
            @AuthenticationPrincipal AuthenticatedUser admin) {
        return ResponseEntity.ok(managementService.updateStatus(id, request, admin));
    }
}
