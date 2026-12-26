package com.tomatolive.modules.restaurant.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.restaurant.domain.MenuItem;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import com.tomatolive.modules.restaurant.repository.MenuItemRepository;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/restaurants")
@Tag(name = "Restaurants", description = "Restaurant discovery and menu catalog")
public class RestaurantCatalogController {

    public record RestaurantSummary(
            UUID id,
            String slug,
            String name,
            String description,
            String addressLine,
            String city,
            String postalCode,
            double latitude,
            double longitude,
            short prepTimeMinutes,
            boolean acceptingOrders
    ) {
        static RestaurantSummary from(Restaurant r) {
            return new RestaurantSummary(
                    r.getId(), r.getSlug(), r.getName(), r.getDescription(),
                    r.getAddressLine(), r.getCity(), r.getPostalCode(),
                    r.getLatitude(), r.getLongitude(), r.getPrepTimeMinutes(), r.isAcceptingOrders());
        }
    }

    public record MenuItemSummary(
            UUID id,
            UUID restaurantId,
            String name,
            String description,
            BigDecimal price,
            String currency,
            boolean available
    ) {
        static MenuItemSummary from(MenuItem m) {
            return new MenuItemSummary(
                    m.getId(), m.getRestaurant().getId(), m.getName(),
                    m.getDescription(), m.getPrice(), m.getCurrency().trim(), m.isAvailable());
        }
    }

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantCatalogController(
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
    }

    @GetMapping
    @Operation(summary = "List active restaurants")
    @SecurityRequirements
    public ResponseEntity<List<RestaurantSummary>> listActive() {
        return ResponseEntity.ok(
                restaurantRepository.findByStatusOrderByNameAsc(RestaurantStatus.ACTIVE).stream()
                        .map(RestaurantSummary::from)
                        .toList());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get active restaurant details")
    @SecurityRequirements
    public ResponseEntity<RestaurantSummary> getById(@PathVariable UUID id) {
        Restaurant r = restaurantRepository.findById(id)
                .filter(rest -> rest.getStatus() == RestaurantStatus.ACTIVE)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RESTAURANT_NOT_FOUND,
                        "Restaurant not found"));
        return ResponseEntity.ok(RestaurantSummary.from(r));
    }

    @GetMapping("/{id}/menu")
    @Operation(summary = "List available menu items for an active restaurant")
    @SecurityRequirements
    public ResponseEntity<List<MenuItemSummary>> listMenu(@PathVariable UUID id) {
        Restaurant r = restaurantRepository.findById(id)
                .filter(rest -> rest.getStatus() == RestaurantStatus.ACTIVE)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RESTAURANT_NOT_FOUND,
                        "Restaurant not found"));
        return ResponseEntity.ok(
                menuItemRepository.findByRestaurantIdAndAvailableTrueOrderByNameAsc(r.getId()).stream()
                        .map(MenuItemSummary::from)
                        .toList());
    }
}
