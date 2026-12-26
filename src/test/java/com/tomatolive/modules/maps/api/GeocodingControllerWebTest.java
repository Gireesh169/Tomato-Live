package com.tomatolive.modules.maps.api;

import com.tomatolive.common.api.GlobalExceptionHandler;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.config.SecurityConfig;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.JwtAuthenticationFilter;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.auth.security.RestSecurityExceptionHandler;
import com.tomatolive.modules.maps.model.GeocodingSuggestion;
import com.tomatolive.modules.maps.service.GeocodingProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GeocodingController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestSecurityExceptionHandler.class,
        GlobalExceptionHandler.class,
        TraceIdFilter.class,
        GeocodingControllerWebTest.FixedClockConfig.class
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
class GeocodingControllerWebTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T04:40:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private GeocodingProvider geocodingProvider;

    @MockitoBean
    private UserRepository userRepository;

    @Test
    void geocodingRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/maps/geocode/search").param("q", "MG Road Vijayawada"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/maps/geocode/reverse").param("lat", "16.5062").param("lng", "80.6480"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void searchAndReverseReturnStructuredSuggestions() throws Exception {
        String token = stubCustomerToken();
        GeocodingSuggestion sample = new GeocodingSuggestion(
                "MG Road, Vijayawada, Andhra Pradesh, 520002, India",
                "MG Road",
                "Vijayawada",
                "520002",
                "IN",
                16.5062,
                80.6480,
                "nominatim");
        when(geocodingProvider.search(anyString(), anyString(), anyInt())).thenReturn(List.of(sample));
        when(geocodingProvider.reverse(16.5062, 80.6480)).thenReturn(Optional.of(sample));

        mockMvc.perform(get("/api/maps/geocode/search")
                        .param("q", "MG Road Vijayawada")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].city").value("Vijayawada"))
                .andExpect(jsonPath("$[0].postalCode").value("520002"))
                .andExpect(jsonPath("$[0].latitude").value(16.5062))
                .andExpect(jsonPath("$[0].longitude").value(80.6480));

        mockMvc.perform(get("/api/maps/geocode/reverse")
                        .param("lat", "16.5062")
                        .param("lng", "80.6480")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.addressLine").value("MG Road"));
    }

    @Test
    void invalidCoordinatesAndProviderFailureAreHandledSafely() throws Exception {
        String token = stubCustomerToken();

        mockMvc.perform(get("/api/maps/geocode/reverse")
                        .param("lat", "95.0")
                        .param("lng", "80.6480")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        when(geocodingProvider.reverse(anyDouble(), anyDouble()))
                .thenThrow(new AppException(HttpStatus.SERVICE_UNAVAILABLE, "GEOCODING_UNAVAILABLE",
                        "Address lookup unavailable"));

        mockMvc.perform(get("/api/maps/geocode/reverse")
                        .param("lat", "16.5062")
                        .param("lng", "80.6480")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("GEOCODING_UNAVAILABLE"));
    }

    private String stubCustomerToken() {
        User customer = new User("cust@tomato.local", "bcrypt-hash", "Customer", UserRole.CUSTOMER);
        ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(customer, "createdAt", FIXED_NOW);
        when(userRepository.findById(customer.getId())).thenReturn(Optional.of(customer));
        return jwtService.generateAccessToken(customer).token();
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
