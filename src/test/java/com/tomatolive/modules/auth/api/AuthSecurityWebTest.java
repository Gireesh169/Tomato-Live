package com.tomatolive.modules.auth.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.domain.RefreshToken;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.RefreshTokenRepository;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.auth.service.AuthService;
import com.tomatolive.modules.customer.repository.CustomerRepository;
import com.tomatolive.modules.platform.service.AuditLogService;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, AuthSecurityWebTest.ProbeController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class,
        AuthorizationGuards.class,
        AuthService.class,
        AuthSecurityWebTest.ProbeController.class,
        AuthSecurityWebTest.FixedClockConfig.class
})
@TestPropertySource(properties = {
        "app.security.bcrypt-strength=4",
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
class AuthSecurityWebTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T12:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private CustomerRepository customerRepository;

    @MockitoBean
    private RefreshTokenRepository refreshTokenRepository;

    @MockitoBean
    private AuditLogService auditLogService;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @BeforeEach
    void resetStubs() {
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
            RefreshToken rt = inv.getArgument(0);
            ReflectionTestUtils.setField(rt, "id", UUID.randomUUID());
            return rt;
        });
    }

    @Test
    void registerIgnoresClientSuppliedRoleAndNeverExposesPasswordHash() throws Exception {
        when(userRepository.existsByEmailIgnoreCase("alice@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(u, "createdAt", FIXED_NOW);
            return u;
        });

        String payload = objectMapper.writeValueAsString(Map.of(
                "email", "alice@example.com",
                "password", "StrongPass1",
                "fullName", "Alice Example",
                "role", "ADMIN"
        ));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value("alice@example.com"))
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.user", not(hasKey("passwordHash"))))
                .andExpect(jsonPath("$.user", not(hasKey("password"))));
    }

    @Test
    void registerValidationFailureReturnsStandardErrorWithTraceId() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "email", "not-an-email",
                "password", "weak",
                "fullName", "A"
        ));

        mockMvc.perform(post("/api/auth/register")
                        .header(TraceIdFilter.TRACE_ID_HEADER, "trace-test-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(TraceIdFilter.TRACE_ID_HEADER, "trace-test-123"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.VALIDATION_ERROR))
                .andExpect(jsonPath("$.message", containsString("email")))
                .andExpect(jsonPath("$.path").value("/api/auth/register"))
                .andExpect(jsonPath("$.traceId").value("trace-test-123"));
    }

    @Test
    void duplicateEmailReturns409StandardError() throws Exception {
        when(userRepository.existsByEmailIgnoreCase("alice@example.com")).thenReturn(true);

        String payload = objectMapper.writeValueAsString(Map.of(
                "email", "alice@example.com",
                "password", "StrongPass1",
                "fullName", "Alice Example"
        ));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.EMAIL_ALREADY_EXISTS))
                .andExpect(jsonPath("$.path").value("/api/auth/register"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void loginWithValidAndInvalidPassword() throws Exception {
        User user = createUser("bob@example.com", "StrongPass1", UserRole.CUSTOMER, true);
        when(userRepository.findByEmailIgnoreCase("bob@example.com")).thenReturn(Optional.of(user));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "bob@example.com",
                                "password", "StrongPass1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.id").value(user.getId().toString()));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "bob@example.com",
                                "password", "WrongPass1"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value(ApiErrorCode.INVALID_CREDENTIALS))
                .andExpect(jsonPath("$.path").value("/api/auth/login"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void refreshAndLogoutEndpointsWork() throws Exception {
        User user = createUser("alice@example.com", "StrongPass1", UserRole.CUSTOMER, true);
        String rawRefresh = "sample-refresh-token-value";
        RefreshToken stored = new RefreshToken(
                user,
                AuthServiceTestHelper.sha256(rawRefresh),
                UUID.randomUUID(),
                FIXED_NOW.plus(Duration.ofDays(5)),
                FIXED_NOW.minus(Duration.ofDays(1)));
        ReflectionTestUtils.setField(stored, "id", UUID.randomUUID());

        when(refreshTokenRepository.findByTokenHashForUpdate(AuthServiceTestHelper.sha256(rawRefresh)))
                .thenReturn(Optional.of(stored));

        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", rawRefresh))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());

        mockMvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", rawRefresh))))
                .andExpect(status().isNoContent());
    }

    @Test
    void protectedEndpointRejectsMissingInvalidAndExpiredJwt() throws Exception {
        mockMvc.perform(get("/api/admin/ping"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.UNAUTHORIZED))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(get("/api/admin/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.INVALID_TOKEN))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        User admin = createUser("admin@example.com", "StrongPass1", UserRole.ADMIN, true);
        JwtService pastJwtService = new JwtService(
                new com.tomatolive.modules.auth.security.JwtProperties(
                        Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef0123456789abcdef".getBytes()),
                        "tomato-live",
                        Duration.ofMinutes(5),
                        Duration.ofDays(7)),
                Clock.fixed(FIXED_NOW.minus(Duration.ofMinutes(10)), ZoneOffset.UTC));
        String expiredToken = pastJwtService.generateAccessToken(admin).token();

        mockMvc.perform(get("/api/admin/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.TOKEN_EXPIRED))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void disabledAccountWithValidJwtIsRejected() throws Exception {
        User disabled = createUser("disabled@example.com", "StrongPass1", UserRole.CUSTOMER, false);
        when(userRepository.findById(disabled.getId())).thenReturn(Optional.of(disabled));
        String token = jwtService.generateAccessToken(disabled).token();

        mockMvc.perform(get("/api/customer/orders/" + disabled.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCOUNT_DISABLED));
    }

    @Test
    void enforcesRoleBasedAuthorizationAcrossAllFourRoles() throws Exception {
        User customer = stubUser("customer@example.com", UserRole.CUSTOMER);
        User restaurant = stubUser("rest@example.com", UserRole.RESTAURANT);
        User rider = stubUser("rider@example.com", UserRole.RIDER);
        User admin = stubUser("admin@example.com", UserRole.ADMIN);

        String customerToken = "Bearer " + jwtService.generateAccessToken(customer).token();
        String restaurantToken = "Bearer " + jwtService.generateAccessToken(restaurant).token();
        String riderToken = "Bearer " + jwtService.generateAccessToken(rider).token();
        String adminToken = "Bearer " + jwtService.generateAccessToken(admin).token();

        mockMvc.perform(get("/api/admin/ping").header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));
        mockMvc.perform(get("/api/admin/ping").header(HttpHeaders.AUTHORIZATION, restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/ping").header(HttpHeaders.AUTHORIZATION, riderToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/ping").header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/restaurant/ping").header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/restaurant/ping").header(HttpHeaders.AUTHORIZATION, restaurantToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/rider/ping").header(HttpHeaders.AUTHORIZATION, restaurantToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/rider/ping").header(HttpHeaders.AUTHORIZATION, riderToken))
                .andExpect(status().isOk());
    }

    @Test
    void preventsCrossCustomerOrderAccessAndCrossRiderOfferAcceptance() throws Exception {
        User customerA = stubUser("cust-a@example.com", UserRole.CUSTOMER);
        User customerB = stubUser("cust-b@example.com", UserRole.CUSTOMER);
        User riderA = stubUser("rider-a@example.com", UserRole.RIDER);
        User riderB = stubUser("rider-b@example.com", UserRole.RIDER);
        User admin = stubUser("admin@example.com", UserRole.ADMIN);

        String customerAToken = "Bearer " + jwtService.generateAccessToken(customerA).token();
        String riderAToken = "Bearer " + jwtService.generateAccessToken(riderA).token();
        String adminToken = "Bearer " + jwtService.generateAccessToken(admin).token();

        // Customer A can access own order, denied on Customer B's order
        mockMvc.perform(get("/api/customer/orders/" + customerA.getId())
                        .header(HttpHeaders.AUTHORIZATION, customerAToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/customer/orders/" + customerB.getId())
                        .header(HttpHeaders.AUTHORIZATION, customerAToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));

        // Rider A can accept own offer, denied on Rider B's offer
        mockMvc.perform(post("/api/rider/offers/" + riderA.getId() + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, riderAToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/rider/offers/" + riderB.getId() + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, riderAToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));

        // Admin retains oversight access
        mockMvc.perform(get("/api/customer/orders/" + customerB.getId())
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/rider/offers/" + riderB.getId() + "/accept")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk());

        // Cross-restaurant resource protection
        User restA = stubUser("rest-a@example.com", UserRole.RESTAURANT);
        User restB = stubUser("rest-b@example.com", UserRole.RESTAURANT);
        String restAToken = "Bearer " + jwtService.generateAccessToken(restA).token();

        mockMvc.perform(get("/api/restaurant/" + restA.getId() + "/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, restAToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/restaurant/" + restB.getId() + "/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, restAToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ApiErrorCode.ACCESS_DENIED));
        mockMvc.perform(get("/api/restaurant/" + restB.getId() + "/dashboard")
                        .header(HttpHeaders.AUTHORIZATION, adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void corsAllowsConfiguredOriginAndRejectsUnknownOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));

        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://untrusted.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
    }

    private User stubUser(String email, UserRole role) {
        User user = createUser(email, "StrongPass1", role, true);
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    private User createUser(String email, String rawPassword, UserRole role, boolean enabled) {
        User user = new User(email, encoder.encode(rawPassword), "Test User", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(user, "createdAt", FIXED_NOW);
        if (!enabled) {
            user.disable();
        }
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

    static final class AuthServiceTestHelper {
        static String sha256(String value) {
            try {
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                return java.util.HexFormat.of().formatHex(
                        digest.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    @RestController
    static class ProbeController {

        @GetMapping("/api/admin/ping")
        String adminPing() {
            return "ok";
        }

        @GetMapping("/api/restaurant/ping")
        String restaurantPing() {
            return "ok";
        }

        @GetMapping("/api/rider/ping")
        String riderPing() {
            return "ok";
        }

        @GetMapping("/api/customer/orders/{customerId}")
        @PreAuthorize("@authz.canAccessCustomerOrder(authentication, #customerId)")
        String customerOrder(@PathVariable UUID customerId) {
            return "ok";
        }

        @PostMapping("/api/rider/offers/{riderId}/accept")
        @PreAuthorize("@authz.canAcceptRiderOffer(authentication, #riderId)")
        String acceptOffer(@PathVariable UUID riderId) {
            return "ok";
        }

        @GetMapping("/api/restaurant/{ownerId}/dashboard")
        @PreAuthorize("@authz.canAccessRestaurantResource(authentication, #ownerId)")
        String restaurantDashboard(@PathVariable UUID ownerId) {
            return "ok";
        }
    }
}
