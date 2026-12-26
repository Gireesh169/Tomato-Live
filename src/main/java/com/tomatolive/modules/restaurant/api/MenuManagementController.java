package com.tomatolive.modules.restaurant.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.restaurant.api.dto.MenuItemRequest;
import com.tomatolive.modules.restaurant.api.dto.MenuItemResponse;
import com.tomatolive.modules.restaurant.service.RestaurantManagementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants/{restaurantId}/menu")
@PreAuthorize("hasAnyRole('ADMIN', 'RESTAURANT')")
@Tag(name = "Menu Management", description = "ADMIN or owning RESTAURANT menu item CRUD and availability")
public class MenuManagementController {

    public record AvailabilityRequest(@NotNull Boolean available) {
    }

    private final RestaurantManagementService managementService;

    public MenuManagementController(RestaurantManagementService managementService) {
        this.managementService = managementService;
    }

    @GetMapping("/manage")
    @Operation(summary = "List all menu items (available and unavailable) for management")
    public ResponseEntity<List<MenuItemResponse>> listForManagement(
            @PathVariable UUID restaurantId,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(managementService.listMenuForManagement(restaurantId, currentUser));
    }

    @PostMapping
    @Operation(summary = "Add a menu item to a restaurant")
    public ResponseEntity<MenuItemResponse> create(
            @PathVariable UUID restaurantId,
            @Valid @RequestBody MenuItemRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(managementService.addMenuItem(restaurantId, request, currentUser));
    }

    @PutMapping("/{itemId}")
    @Operation(summary = "Update a menu item")
    public ResponseEntity<MenuItemResponse> update(
            @PathVariable UUID restaurantId,
            @PathVariable UUID itemId,
            @Valid @RequestBody MenuItemRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(managementService.updateMenuItem(restaurantId, itemId, request, currentUser));
    }

    @PatchMapping("/{itemId}/availability")
    @Operation(summary = "Toggle menu item availability")
    public ResponseEntity<MenuItemResponse> updateAvailability(
            @PathVariable UUID restaurantId,
            @PathVariable UUID itemId,
            @Valid @RequestBody AvailabilityRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(
                managementService.setMenuItemAvailability(restaurantId, itemId, request.available(), currentUser));
    }

    @DeleteMapping("/{itemId}")
    @Operation(summary = "Delete a menu item")
    public ResponseEntity<Void> delete(
            @PathVariable UUID restaurantId,
            @PathVariable UUID itemId,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        managementService.deleteMenuItem(restaurantId, itemId, currentUser);
        return ResponseEntity.noContent().build();
    }
}
