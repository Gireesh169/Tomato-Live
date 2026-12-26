package com.tomatolive.modules.auth.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.dto.AuthResponse;
import com.tomatolive.modules.auth.api.dto.LoginRequest;
import com.tomatolive.modules.auth.api.dto.RegisterRequest;
import com.tomatolive.modules.auth.domain.RefreshToken;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.RefreshTokenRepository;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.auth.security.JwtProperties;
import com.tomatolive.modules.auth.security.JwtService;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.customer.repository.CustomerRepository;
import com.tomatolive.modules.platform.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final String SECRET = Base64.getEncoder().encodeToString(
            "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes());
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    @Mock
    private UserRepository userRepository;

    @Mock
    private CustomerRepository customerRepository;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private AuditLogService auditLogService;

    private PasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        JwtProperties properties = new JwtProperties(
                SECRET, "tomato-live", Duration.ofMinutes(15), Duration.ofDays(7));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        JwtService jwtService = new JwtService(properties, clock);
        authService = new AuthService(
                userRepository, customerRepository, refreshTokenRepository, passwordEncoder, jwtService, properties, auditLogService, clock);
    }

    @Test
    void registerHashesPasswordAssignsCustomerAndStoresOnlyHashedRefreshToken() {
        when(userRepository.existsByEmailIgnoreCase("alice@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(u, "createdAt", NOW);
            return u;
        });
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
            RefreshToken rt = inv.getArgument(0);
            ReflectionTestUtils.setField(rt, "id", UUID.randomUUID());
            return rt;
        });
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse response = authService.register(
                new RegisterRequest("  Alice@Example.COM ", "StrongPass1", "Alice Doe"));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();

        assertThat(savedUser.getEmail()).isEqualTo("alice@example.com");
        assertThat(savedUser.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(savedUser.getPasswordHash()).isNotEqualTo("StrongPass1");
        assertThat(passwordEncoder.matches("StrongPass1", savedUser.getPasswordHash())).isTrue();

        ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(tokenCaptor.capture());
        RefreshToken savedToken = tokenCaptor.getValue();
        assertThat(savedToken.getTokenHash()).hasSize(64);
        assertThat(savedToken.getTokenHash()).isNotEqualTo(response.refreshToken());
        assertThat(savedToken.getTokenHash()).isEqualTo(AuthService.sha256Hex(response.refreshToken()));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.user().role()).isEqualTo(UserRole.CUSTOMER);
        assertThat(response.user().email()).isEqualTo("alice@example.com");
        verify(auditLogService).record(
                org.mockito.ArgumentMatchers.eq(savedUser),
                org.mockito.ArgumentMatchers.eq("CUSTOMER"),
                org.mockito.ArgumentMatchers.eq("AUTH_REGISTER"),
                org.mockito.ArgumentMatchers.eq("USER"),
                org.mockito.ArgumentMatchers.eq(savedUser.getId()),
                org.mockito.ArgumentMatchers.eq("SUCCESS"),
                any());
    }

    @Test
    void registerRejectsDuplicateEmail() {
        when(userRepository.existsByEmailIgnoreCase("alice@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("ALICE@example.com", "StrongPass1", "Alice")))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.EMAIL_ALREADY_EXISTS);
                });
    }

    @Test
    void loginSucceedsWithValidCredentials() {
        User user = enabledUser("bob@example.com", "SecretPass9", UserRole.RIDER);
        when(userRepository.findByEmailIgnoreCase("bob@example.com")).thenReturn(Optional.of(user));
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
            RefreshToken rt = inv.getArgument(0);
            ReflectionTestUtils.setField(rt, "id", UUID.randomUUID());
            return rt;
        });
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse response = authService.login(new LoginRequest("bob@example.com", "SecretPass9"));

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        assertThat(response.user().role()).isEqualTo(UserRole.RIDER);
    }

    @Test
    void loginRejectsInvalidPasswordAndUnknownEmail() {
        User user = enabledUser("bob@example.com", "SecretPass9", UserRole.CUSTOMER);
        when(userRepository.findByEmailIgnoreCase("bob@example.com")).thenReturn(Optional.of(user));
        when(userRepository.findByEmailIgnoreCase("ghost@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("bob@example.com", "WrongPass1")))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.INVALID_CREDENTIALS);
                });

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost@example.com", "WrongPass1")))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_CREDENTIALS));
    }

    @Test
    void loginRejectsDisabledAccount() {
        User disabled = enabledUser("disabled@example.com", "SecretPass9", UserRole.CUSTOMER);
        disabled.disable();
        when(userRepository.findByEmailIgnoreCase("disabled@example.com")).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> authService.login(new LoginRequest("disabled@example.com", "SecretPass9")))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ACCOUNT_DISABLED);
                });
    }

    @Test
    void refreshRotatesTokenAndPreservesFamily() {
        User user = enabledUser("alice@example.com", "StrongPass1", UserRole.CUSTOMER);
        UUID familyId = UUID.randomUUID();
        String oldRaw = "old-opaque-refresh-token";
        RefreshToken existing = new RefreshToken(
                user, AuthService.sha256Hex(oldRaw), familyId, NOW.plus(Duration.ofDays(3)), NOW.minus(Duration.ofDays(1)));
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());

        UUID newTokenId = UUID.randomUUID();
        when(refreshTokenRepository.findByTokenHashForUpdate(AuthService.sha256Hex(oldRaw)))
                .thenReturn(Optional.of(existing));
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
            RefreshToken rt = inv.getArgument(0);
            ReflectionTestUtils.setField(rt, "id", newTokenId);
            return rt;
        });

        AuthResponse rotated = authService.refresh(oldRaw);

        assertThat(existing.isRevoked()).isTrue();
        assertThat(existing.getReplacedById()).isEqualTo(newTokenId);
        assertThat(rotated.refreshToken()).isNotEqualTo(oldRaw);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        assertThat(captor.getValue().getFamilyId()).isEqualTo(familyId);
    }

    @Test
    void refreshReuseOfRevokedTokenRevokesEntireFamily() {
        User user = enabledUser("alice@example.com", "StrongPass1", UserRole.CUSTOMER);
        UUID familyId = UUID.randomUUID();
        String reusedRaw = "revoked-refresh-token";
        RefreshToken revoked = new RefreshToken(
                user, AuthService.sha256Hex(reusedRaw), familyId, NOW.plus(Duration.ofDays(3)), NOW.minus(Duration.ofDays(1)));
        revoked.revoke(NOW.minus(Duration.ofMinutes(10)));

        when(refreshTokenRepository.findByTokenHashForUpdate(AuthService.sha256Hex(reusedRaw)))
                .thenReturn(Optional.of(revoked));

        assertThatThrownBy(() -> authService.refresh(reusedRaw))
                .isInstanceOf(RefreshTokenStateException.class)
                .satisfies(ex -> {
                    RefreshTokenStateException appEx = (RefreshTokenStateException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.REFRESH_TOKEN_REVOKED);
                });

        verify(refreshTokenRepository).revokeFamily(familyId, NOW);
    }

    @Test
    void refreshRejectsExpiredTokenAndMarksRevoked() {
        User user = enabledUser("alice@example.com", "StrongPass1", UserRole.CUSTOMER);
        String expiredRaw = "expired-refresh-token";
        RefreshToken expired = new RefreshToken(
                user, AuthService.sha256Hex(expiredRaw), UUID.randomUUID(), NOW.minus(Duration.ofSeconds(1)), NOW.minus(Duration.ofDays(7)));

        when(refreshTokenRepository.findByTokenHashForUpdate(AuthService.sha256Hex(expiredRaw)))
                .thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> authService.refresh(expiredRaw))
                .isInstanceOf(RefreshTokenStateException.class)
                .satisfies(ex -> assertThat(((RefreshTokenStateException) ex).getCode())
                        .isEqualTo(ApiErrorCode.REFRESH_TOKEN_EXPIRED));

        assertThat(expired.isRevoked()).isTrue();
    }

    @Test
    void logoutRevokesFamilyAndBlocksCrossUserLogout() {
        User owner = enabledUser("owner@example.com", "StrongPass1", UserRole.CUSTOMER);
        User other = enabledUser("other@example.com", "StrongPass1", UserRole.CUSTOMER);
        UUID familyId = UUID.randomUUID();
        String raw = "active-refresh-token";
        RefreshToken token = new RefreshToken(
                owner, AuthService.sha256Hex(raw), familyId, NOW.plus(Duration.ofDays(7)), NOW);

        when(refreshTokenRepository.findByTokenHashForUpdate(AuthService.sha256Hex(raw)))
                .thenReturn(Optional.of(token));

        assertThatThrownBy(() -> authService.logout(raw, AuthenticatedUser.from(other)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED);
                });

        authService.logout(raw, AuthenticatedUser.from(owner));
        verify(refreshTokenRepository).revokeFamily(familyId, NOW);
    }

    private User enabledUser(String email, String rawPassword, UserRole role) {
        User user = new User(email, passwordEncoder.encode(rawPassword), "Test User", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(user, "createdAt", NOW);
        return user;
    }
}
