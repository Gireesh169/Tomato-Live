package com.tomatolive.modules.restaurant.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.platform.service.AuditLogService;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantRequest;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantResponse;
import com.tomatolive.modules.restaurant.api.dto.AdminRestaurantStatusRequest;
import com.tomatolive.modules.restaurant.api.dto.MenuItemRequest;
import com.tomatolive.modules.restaurant.api.dto.MenuItemResponse;
import com.tomatolive.modules.restaurant.domain.MenuItem;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import com.tomatolive.modules.restaurant.repository.MenuItemRepository;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class RestaurantManagementService {

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final UserRepository userRepository;
    private final AuthorizationGuards authorizationGuards;
    private final AuditLogService auditLogService;

    public RestaurantManagementService(
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            UserRepository userRepository,
            AuthorizationGuards authorizationGuards,
            AuditLogService auditLogService) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.userRepository = userRepository;
        this.authorizationGuards = authorizationGuards;
        this.auditLogService = auditLogService;
    }

    @Transactional(readOnly = true)
    public List<AdminRestaurantResponse> listAll(String query, RestaurantStatus status) {
        String pattern = (query == null || query.isBlank())
                ? null
                : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        List<Restaurant> rows = (pattern == null && status == null)
                ? restaurantRepository.findAllByOrderByNameAsc()
                : restaurantRepository.searchAll(pattern, status);
        return rows.stream().map(AdminRestaurantResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public AdminRestaurantResponse getById(UUID restaurantId) {
        return AdminRestaurantResponse.from(loadRestaurant(restaurantId));
    }

    @Transactional
    public AdminRestaurantResponse createRestaurant(AdminRestaurantRequest req, AuthenticatedUser admin) {
        UUID ownerId = req.ownerUserId() != null ? req.ownerUserId() : admin.id();
        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                        "Referenced ownerUserId does not exist"));

        String slug = resolveUniqueSlug(req.slug(), req.name(), null);
        RestaurantStatus status = req.status() != null ? req.status() : RestaurantStatus.ACTIVE;
        boolean acceptingOrders = req.acceptingOrders() != null
                ? req.acceptingOrders()
                : status == RestaurantStatus.ACTIVE;
        String countryCode = normalizeCountryCode(req.countryCode());
        String timezone = blankOrDefault(req.timezone(), "Asia/Kolkata");
        short prepMinutes = req.prepTimeMinutes() != null ? req.prepTimeMinutes() : 20;

        Restaurant restaurant = Restaurant.create(
                owner,
                slug,
                req.name().trim(),
                trimToNull(req.description()),
                trimToNull(req.phone()),
                trimToNull(req.email()),
                req.addressLine().trim(),
                req.city().trim(),
                req.postalCode().trim(),
                countryCode,
                req.latitude(),
                req.longitude(),
                timezone,
                status,
                prepMinutes,
                acceptingOrders);
        Restaurant saved = restaurantRepository.save(restaurant);

        User actor = userRepository.findById(admin.id()).orElse(null);
        auditLogService.record(actor, admin.role().name(), "RESTAURANT_CREATED", "RESTAURANT", saved.getId(),
                "SUCCESS", Map.of("slug", saved.getSlug(), "status", saved.getStatus().name()));
        return AdminRestaurantResponse.from(saved);
    }

    @Transactional
    public AdminRestaurantResponse updateRestaurant(UUID restaurantId, AdminRestaurantRequest req, AuthenticatedUser admin) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        String slug = resolveUniqueSlug(req.slug(), req.name(), restaurantId);
        String countryCode = normalizeCountryCode(req.countryCode());
        String timezone = blankOrDefault(req.timezone(), restaurant.getTimezone());
        short prepMinutes = req.prepTimeMinutes() != null ? req.prepTimeMinutes() : restaurant.getPrepTimeMinutes();
        boolean acceptingOrders = req.acceptingOrders() != null ? req.acceptingOrders() : restaurant.isAcceptingOrders();

        restaurant.updateDetails(
                slug,
                req.name().trim(),
                trimToNull(req.description()),
                trimToNull(req.phone()),
                trimToNull(req.email()),
                req.addressLine().trim(),
                req.city().trim(),
                req.postalCode().trim(),
                countryCode,
                req.latitude(),
                req.longitude(),
                timezone,
                prepMinutes,
                acceptingOrders);
        if (req.status() != null) {
            restaurant.setStatus(req.status());
        }
        Restaurant saved = restaurantRepository.save(restaurant);

        User actor = userRepository.findById(admin.id()).orElse(null);
        auditLogService.record(actor, admin.role().name(), "RESTAURANT_UPDATED", "RESTAURANT", saved.getId(),
                "SUCCESS", Map.of("status", saved.getStatus().name()));
        return AdminRestaurantResponse.from(saved);
    }

    @Transactional
    public AdminRestaurantResponse updateStatus(
            UUID restaurantId, AdminRestaurantStatusRequest req, AuthenticatedUser admin) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        restaurant.setStatus(req.status());
        if (req.acceptingOrders() != null) {
            restaurant.setAcceptingOrders(req.acceptingOrders());
        } else {
            restaurant.setAcceptingOrders(req.status() == RestaurantStatus.ACTIVE);
        }
        Restaurant saved = restaurantRepository.save(restaurant);

        User actor = userRepository.findById(admin.id()).orElse(null);
        auditLogService.record(actor, admin.role().name(), "RESTAURANT_STATUS_CHANGED", "RESTAURANT", saved.getId(),
                "SUCCESS", Map.of("status", saved.getStatus().name(), "acceptingOrders", saved.isAcceptingOrders()));
        return AdminRestaurantResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<MenuItemResponse> listMenuForManagement(UUID restaurantId, AuthenticatedUser actor) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        authorizationGuards.assertRestaurantOwnerAccess(actor, restaurant.getOwnerUser().getId());
        return menuItemRepository.findByRestaurantIdOrderByNameAsc(restaurantId).stream()
                .map(MenuItemResponse::from)
                .toList();
    }

    @Transactional
    public MenuItemResponse addMenuItem(UUID restaurantId, MenuItemRequest req, AuthenticatedUser actor) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        authorizationGuards.assertRestaurantOwnerAccess(actor, restaurant.getOwnerUser().getId());

        String currency = blankOrDefault(req.currency(), "INR").toUpperCase(Locale.ROOT);
        boolean available = req.available() == null || req.available();
        MenuItem item = new MenuItem(
                restaurant,
                req.name().trim(),
                trimToNull(req.description()),
                req.price().setScale(2, RoundingMode.HALF_UP),
                currency,
                available);
        MenuItem saved = menuItemRepository.save(item);

        User actorUser = userRepository.findById(actor.id()).orElse(null);
        auditLogService.record(actorUser, actor.role().name(), "MENU_ITEM_CREATED", "MENU_ITEM", saved.getId(),
                "SUCCESS", Map.of("restaurantId", restaurantId.toString()));
        return MenuItemResponse.from(saved);
    }

    @Transactional
    public MenuItemResponse updateMenuItem(
            UUID restaurantId, UUID itemId, MenuItemRequest req, AuthenticatedUser actor) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        authorizationGuards.assertRestaurantOwnerAccess(actor, restaurant.getOwnerUser().getId());
        MenuItem item = loadMenuItem(restaurantId, itemId);

        String currency = blankOrDefault(req.currency(), item.getCurrency().trim()).toUpperCase(Locale.ROOT);
        boolean available = req.available() != null ? req.available() : item.isAvailable();
        item.updateDetails(
                req.name().trim(),
                trimToNull(req.description()),
                req.price().setScale(2, RoundingMode.HALF_UP),
                currency,
                available);
        MenuItem saved = menuItemRepository.save(item);

        User actorUser = userRepository.findById(actor.id()).orElse(null);
        auditLogService.record(actorUser, actor.role().name(), "MENU_ITEM_UPDATED", "MENU_ITEM", saved.getId(),
                "SUCCESS", Map.of("restaurantId", restaurantId.toString()));
        return MenuItemResponse.from(saved);
    }

    @Transactional
    public MenuItemResponse setMenuItemAvailability(
            UUID restaurantId, UUID itemId, boolean available, AuthenticatedUser actor) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        authorizationGuards.assertRestaurantOwnerAccess(actor, restaurant.getOwnerUser().getId());
        MenuItem item = loadMenuItem(restaurantId, itemId);
        item.setAvailable(available);
        MenuItem saved = menuItemRepository.save(item);

        User actorUser = userRepository.findById(actor.id()).orElse(null);
        auditLogService.record(actorUser, actor.role().name(), "MENU_ITEM_AVAILABILITY_CHANGED", "MENU_ITEM",
                saved.getId(), "SUCCESS", Map.of("restaurantId", restaurantId.toString(), "available", available));
        return MenuItemResponse.from(saved);
    }

    @Transactional
    public void deleteMenuItem(UUID restaurantId, UUID itemId, AuthenticatedUser actor) {
        Restaurant restaurant = loadRestaurant(restaurantId);
        authorizationGuards.assertRestaurantOwnerAccess(actor, restaurant.getOwnerUser().getId());
        MenuItem item = loadMenuItem(restaurantId, itemId);
        menuItemRepository.delete(item);

        User actorUser = userRepository.findById(actor.id()).orElse(null);
        auditLogService.record(actorUser, actor.role().name(), "MENU_ITEM_DELETED", "MENU_ITEM", itemId,
                "SUCCESS", Map.of("restaurantId", restaurantId.toString()));
    }

    private Restaurant loadRestaurant(UUID restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RESTAURANT_NOT_FOUND,
                        "Restaurant not found"));
    }

    private MenuItem loadMenuItem(UUID restaurantId, UUID itemId) {
        return menuItemRepository.findByIdAndRestaurantId(itemId, restaurantId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.MENU_ITEM_NOT_FOUND,
                        "Menu item not found"));
    }

    private String resolveUniqueSlug(String requestedSlug, String name, UUID excludeId) {
        String source = (requestedSlug != null && !requestedSlug.isBlank()) ? requestedSlug : name;
        String base = source.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isBlank()) {
            base = "restaurant";
        }
        if (base.length() > 100) {
            base = base.substring(0, 100);
        }
        boolean exists = excludeId == null
                ? restaurantRepository.existsBySlug(base)
                : restaurantRepository.existsBySlugAndIdNot(base, excludeId);
        if (!exists) {
            return base;
        }
        if (requestedSlug != null && !requestedSlug.isBlank()) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.VALIDATION_ERROR,
                    "A restaurant with this slug already exists");
        }
        String candidate = base + "-" + UUID.randomUUID().toString().substring(0, 8);
        return candidate.length() > 120 ? candidate.substring(0, 120) : candidate;
    }

    private static String normalizeCountryCode(String code) {
        return (code == null || code.isBlank()) ? "IN" : code.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankOrDefault(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
