package com.tomatolive.modules.restaurant.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.platform.service.AuditLogService;
import com.tomatolive.modules.restaurant.domain.MenuItem;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import com.tomatolive.modules.restaurant.repository.MenuItemRepository;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import com.tomatolive.modules.restaurant.service.RestaurantManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        AdminRestaurantController.class,
        MenuManagementController.class,
        RestaurantCatalogController.class
})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class,
        AuthorizationGuards.class,
        RestaurantManagementService.class,
        RestaurantManagementWebTest.FixedClockConfig.class
})
@TestPropertySource(properties = {
        "app.security.bcrypt-strength=4",
        "app.security.cors.allowed-origins=http://localhost:5173,http://127.0.0.1:5173",
        "app.security.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWYwMTIzNDU2Nzg5YWJjZGVm",
        "app.security.jwt.issuer=tomato-live",
        "app.security.jwt.access-token-ttl=PT15M",
        "app.security.jwt.refresh-token-ttl=P7D",
        "app.payments.webhook.secret=test-only-webhook-signing-key-placeholder",
        "app.payments.webhook.provider=default",
        "app.payments.webhook.timestamp-tolerance=PT5M",
        "app.payments.webhook.max-body-bytes=1048576",
        "app.rider-location.heartbeat-timeout=PT60S",
        "app.rider-location.max-future-clock-skew=PT30S",
        "app.rider-location.cleanup-interval-ms=10000",
        "app.rider-location.default-search-radius-meters=3000",
        "app.rider-location.max-search-radius-meters=25000",
        "app.rider-location.batch.queue-capacity=1000",
        "app.rider-location.batch.batch-size=100",
        "app.rider-location.batch.flush-interval-ms=2000",
        "app.dispatch.offer-ttl=PT30S",
        "app.dispatch.search-radius-meters=5000",
        "app.dispatch.max-candidates=20",
        "app.dispatch.max-retries=5",
        "app.dispatch.retry-delay-ms=5000",
        "app.dispatch.worker-concurrency=4",
        "app.dispatch.offer-expiry-scan-ms=2000",
        "app.dispatch.offer-expiry-batch-size=200",
        "app.dispatch.outbox.poll-interval-ms=1000",
        "app.dispatch.outbox.batch-size=100",
        "app.dispatch.outbox.max-attempts=8",
        "app.dispatch.outbox.base-backoff-ms=1000",
        "app.tracking.sse-timeout-ms=60000",
        "app.tracking.heartbeat-interval-ms=15000",
        "app.tracking.replay-buffer-size=50",
        "app.tracking.replay-ttl=PT30M",
        "app.tracking.eta.routing-base-url=",
        "app.tracking.eta.routing-timeout-ms=2000",
        "app.tracking.eta.cache-ttl=PT60S",
        "app.tracking.eta.min-recalc-distance-meters=75",
        "app.tracking.eta.confidence-lower-ratio=0.10",
        "app.tracking.eta.confidence-upper-ratio=0.25",
        "app.support.ai-service-base-url=",
        "app.support.ai-service-timeout-ms=5000",
        "app.support.assignment-delay-threshold-minutes=5",
        "app.support.transit-delay-buffer-minutes=10",
        "app.support.location-stale-seconds=60",
        "app.support.congestion-speed-threshold-mps=4.0"
})
class RestaurantManagementWebTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T04:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private RestaurantRepository restaurantRepository;

    @MockitoBean
    private MenuItemRepository menuItemRepository;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private AuditLogService auditLogService;

    private List<Restaurant> restaurants;
    private List<MenuItem> menuItems;

    @BeforeEach
    void setUp() {
        restaurants = new ArrayList<>();
        menuItems = new ArrayList<>();

        when(restaurantRepository.save(any(Restaurant.class))).thenAnswer(inv -> {
            Restaurant r = inv.getArgument(0);
            if (r.getId() == null) {
                ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
                ReflectionTestUtils.setField(r, "createdAt", FIXED_NOW);
                restaurants.add(r);
            }
            ReflectionTestUtils.setField(r, "updatedAt", FIXED_NOW);
            return r;
        });
        when(restaurantRepository.findById(any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return restaurants.stream().filter(r -> id.equals(r.getId())).findFirst();
        });
        when(restaurantRepository.findByStatusOrderByNameAsc(RestaurantStatus.ACTIVE)).thenAnswer(inv ->
                restaurants.stream().filter(r -> r.getStatus() == RestaurantStatus.ACTIVE).toList());
        when(restaurantRepository.findAllByOrderByNameAsc()).thenAnswer(inv -> List.copyOf(restaurants));
        when(restaurantRepository.existsBySlug(anyString())).thenAnswer(inv -> {
            String slug = inv.getArgument(0);
            return restaurants.stream().anyMatch(r -> slug.equals(r.getSlug()));
        });

        when(menuItemRepository.save(any(MenuItem.class))).thenAnswer(inv -> {
            MenuItem m = inv.getArgument(0);
            if (m.getId() == null) {
                ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
                ReflectionTestUtils.setField(m, "createdAt", FIXED_NOW);
                menuItems.add(m);
            }
            ReflectionTestUtils.setField(m, "updatedAt", FIXED_NOW);
            return m;
        });
        when(menuItemRepository.findByRestaurantIdAndAvailableTrueOrderByNameAsc(any(UUID.class))).thenAnswer(inv -> {
            UUID rid = inv.getArgument(0);
            return menuItems.stream()
                    .filter(m -> rid.equals(m.getRestaurant().getId()) && m.isAvailable())
                    .toList();
        });
        when(menuItemRepository.findByRestaurantIdOrderByNameAsc(any(UUID.class))).thenAnswer(inv -> {
            UUID rid = inv.getArgument(0);
            return menuItems.stream().filter(m -> rid.equals(m.getRestaurant().getId())).toList();
        });
        when(menuItemRepository.findByIdAndRestaurantId(any(UUID.class), any(UUID.class))).thenAnswer(inv -> {
            UUID iid = inv.getArgument(0);
            UUID rid = inv.getArgument(1);
            return menuItems.stream()
                    .filter(m -> iid.equals(m.getId()) && rid.equals(m.getRestaurant().getId()))
                    .findFirst();
        });
    }

    @Test
    void adminCreatesAndActivatesRestaurantAndCustomerBrowsesOnlyActive() throws Exception {
        User admin = stubUser("admin@tomato.local", UserRole.ADMIN);
        String adminToken = jwtService.generateAccessToken(admin).token();

        String body = objectMapper.writeValueAsString(Map.ofEntries(
                Map.entry("name", "Spice Route Kitchen"),
                Map.entry("description", "Fresh South Indian kitchen"),
                Map.entry("phone", "+919876543210"),
                Map.entry("email", "hello@spiceroute.example"),
                Map.entry("addressLine", "12 MG Road"),
                Map.entry("city", "Vijayawada"),
                Map.entry("postalCode", "520001"),
                Map.entry("countryCode", "IN"),
                Map.entry("latitude", 16.5062),
                Map.entry("longitude", 80.6480),
                Map.entry("prepTimeMinutes", 25),
                Map.entry("status", "PAUSED"),
                Map.entry("acceptingOrders", false)
        ));

        // 1. Admin creates an inactive restaurant
        String createdJson = mockMvc.perform(post("/api/admin/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Spice Route Kitchen"))
                .andExpect(jsonPath("$.status").value("PAUSED"))
                .andReturn().getResponse().getContentAsString();
        String restaurantId = objectMapper.readTree(createdJson).get("id").asText();

        // 6. Inactive restaurant does NOT appear publicly
        mockMvc.perform(get("/api/restaurants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/restaurants/" + restaurantId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.RESTAURANT_NOT_FOUND));

        // 2. Admin activates restaurant
        mockMvc.perform(patch("/api/admin/restaurants/" + restaurantId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "ACTIVE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.acceptingOrders").value(true));

        // 3. Restaurant now appears on public customer endpoint
        mockMvc.perform(get("/api/restaurants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(restaurantId))
                .andExpect(jsonPath("$[0].name").value("Spice Route Kitchen"));
    }

    @Test
    void adminAndOwningRestaurantManageMenuAndCustomerSeesOnlyAvailableItems() throws Exception {
        User admin = stubUser("admin@tomato.local", UserRole.ADMIN);
        User owner = stubUser("owner@tomato.local", UserRole.RESTAURANT);
        User otherOwner = stubUser("other@tomato.local", UserRole.RESTAURANT);
        String adminToken = jwtService.generateAccessToken(admin).token();
        String ownerToken = jwtService.generateAccessToken(owner).token();
        String otherOwnerToken = jwtService.generateAccessToken(otherOwner).token();

        Restaurant r = Restaurant.active(owner, "dosa-palace", "Dosa Palace", "45 Main St",
                "Vijayawada", "520002", "IN", 16.51, 80.65, "Asia/Kolkata", (short) 15);
        ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
        restaurants.add(r);

        // 4a. Owner adds an available item
        String item1Json = mockMvc.perform(post("/api/restaurants/" + r.getId() + "/menu")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Masala Dosa",
                                "description", "Crispy crepe with spiced potato",
                                "price", new BigDecimal("120.00"),
                                "currency", "INR",
                                "available", true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Masala Dosa"))
                .andReturn().getResponse().getContentAsString();
        String item1Id = objectMapper.readTree(item1Json).get("id").asText();

        // 4b. Admin adds an unavailable item
        mockMvc.perform(post("/api/restaurants/" + r.getId() + "/menu")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Seasonal Thali",
                                "price", new BigDecimal("250.00"),
                                "currency", "INR",
                                "available", false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.available").value(false));

        // Non-owning restaurant owner is forbidden
        mockMvc.perform(post("/api/restaurants/" + r.getId() + "/menu")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Unauthorized Item",
                                "price", new BigDecimal("99.00"),
                                "currency", "INR"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));

        // 5. Customer sees only available items publicly
        mockMvc.perform(get("/api/restaurants/" + r.getId() + "/menu"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("Masala Dosa"));

        // Owner deletes item
        mockMvc.perform(delete("/api/restaurants/" + r.getId() + "/menu/" + item1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void unauthorizedCustomerCannotCreateRestaurantsOrManageMenus() throws Exception {
        User customer = stubUser("customer@tomato.local", UserRole.CUSTOMER);
        String customerToken = jwtService.generateAccessToken(customer).token();

        String restaurantPayload = objectMapper.writeValueAsString(Map.of(
                "name", "Fake Shop",
                "addressLine", "1 Road",
                "city", "City",
                "postalCode", "500001",
                "latitude", 16.5,
                "longitude", 80.6
        ));

        // Unauthenticated -> 401
        mockMvc.perform(post("/api/admin/restaurants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(restaurantPayload))
                .andExpect(status().isUnauthorized());

        // Customer -> 403
        mockMvc.perform(post("/api/admin/restaurants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(restaurantPayload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));

        mockMvc.perform(post("/api/restaurants/" + UUID.randomUUID() + "/menu")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Hacked Dish",
                                "price", new BigDecimal("10.00"),
                                "currency", "INR"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));
    }

    private User stubUser(String email, UserRole role) {
        User user = new User(email, "bcrypt-hash-placeholder", "Test User", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(user, "createdAt", FIXED_NOW);
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}
