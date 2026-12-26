package com.tomatolive.modules.auth.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.dto.AuthResponse;
import com.tomatolive.modules.auth.api.dto.LoginRequest;
import com.tomatolive.modules.auth.api.dto.RegisterRequest;
import com.tomatolive.modules.auth.api.dto.UserResponse;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int REFRESH_TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final AuditLogService auditLogService;
    private final Clock clock;
    private final String dummyPasswordHash;

    public AuthService(
            UserRepository userRepository,
            CustomerRepository customerRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            JwtProperties jwtProperties,
            AuditLogService auditLogService,
            Clock clock) {
        this.userRepository = userRepository;
        this.customerRepository = customerRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.jwtProperties = jwtProperties;
        this.auditLogService = auditLogService;
        this.clock = clock;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.EMAIL_ALREADY_EXISTS,
                    "An account with this email already exists");
        }

        String passwordHash = passwordEncoder.encode(request.password());
        // Public self-registration ALWAYS assigns CUSTOMER; client-supplied roles are never accepted.
        User user = new User(normalizedEmail, passwordHash, request.fullName(), UserRole.CUSTOMER);
        User saved = userRepository.save(user);
        customerRepository.save(new Customer(saved));
        auditLogService.record(saved, saved.getRole().name(), "AUTH_REGISTER", "USER", saved.getId(), "SUCCESS", Map.of());
        return issueTokenPair(saved, UUID.randomUUID());
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        Optional<User> maybeUser = userRepository.findByEmailIgnoreCase(normalizedEmail);

        if (maybeUser.isEmpty()) {
            // Equalize timing to avoid revealing whether an email is registered.
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_CREDENTIALS,
                    "Invalid email or password");
        }

        User user = maybeUser.get();
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditLogService.record(user, user.getRole().name(), "AUTH_LOGIN", "USER", user.getId(),
                    "FAILURE", Map.of("reason", "invalid_credentials"));
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.INVALID_CREDENTIALS,
                    "Invalid email or password");
        }

        if (!user.isEnabled()) {
            auditLogService.record(user, user.getRole().name(), "AUTH_LOGIN", "USER", user.getId(),
                    "DENIED", Map.of("reason", "account_disabled"));
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCOUNT_DISABLED,
                    "Account is disabled");
        }

        auditLogService.record(user, user.getRole().name(), "AUTH_LOGIN", "USER", user.getId(), "SUCCESS", Map.of());
        return issueTokenPair(user, UUID.randomUUID());
    }

    @Transactional(noRollbackFor = RefreshTokenStateException.class)
    public AuthResponse refresh(String rawRefreshToken) {
        Instant now = clock.instant();
        String tokenHash = sha256Hex(rawRefreshToken);

        RefreshToken stored = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new AppException(HttpStatus.UNAUTHORIZED,
                        ApiErrorCode.INVALID_REFRESH_TOKEN, "Invalid refresh token"));

        if (stored.isRevoked()) {
            // Reuse of a revoked token indicates possible theft: revoke the entire token family.
            refreshTokenRepository.revokeFamily(stored.getFamilyId(), now);
            auditLogService.record(stored.getUser(), stored.getUser().getRole().name(),
                    "AUTH_REFRESH_REUSE_DETECTED", "REFRESH_TOKEN", stored.getFamilyId(), "DENIED", Map.of());
            log.warn("Refresh token reuse detected for userId={} familyId={}",
                    stored.getUser().getId(), stored.getFamilyId());
            throw new RefreshTokenStateException(HttpStatus.UNAUTHORIZED,
                    ApiErrorCode.REFRESH_TOKEN_REVOKED, "Refresh token has been revoked");
        }

        if (stored.isExpired(now)) {
            stored.revoke(now);
            throw new RefreshTokenStateException(HttpStatus.UNAUTHORIZED,
                    ApiErrorCode.REFRESH_TOKEN_EXPIRED, "Refresh token has expired");
        }

        User user = stored.getUser();
        if (!user.isEnabled()) {
            refreshTokenRepository.revokeFamily(stored.getFamilyId(), now);
            throw new RefreshTokenStateException(HttpStatus.FORBIDDEN,
                    ApiErrorCode.ACCOUNT_DISABLED, "Account is disabled");
        }

        IssuedRefreshToken next = persistRefreshToken(user, stored.getFamilyId(), now);
        stored.revokeAndReplaceBy(next.entity().getId(), now);
        auditLogService.record(user, user.getRole().name(), "AUTH_REFRESH", "REFRESH_TOKEN",
                stored.getFamilyId(), "SUCCESS", Map.of());

        JwtService.IssuedAccessToken accessToken = jwtService.generateAccessToken(user);
        return AuthResponse.bearer(
                accessToken.token(),
                accessToken.expiresAt(),
                next.rawToken(),
                next.entity().getExpiresAt(),
                UserResponse.from(user));
    }

    @Transactional
    public void logout(String rawRefreshToken, AuthenticatedUser currentUser) {
        Instant now = clock.instant();
        String tokenHash = sha256Hex(rawRefreshToken);

        Optional<RefreshToken> maybeToken = refreshTokenRepository.findByTokenHashForUpdate(tokenHash);
        if (maybeToken.isEmpty()) {
            // Idempotent logout: do not disclose whether a token existed.
            return;
        }

        RefreshToken token = maybeToken.get();
        if (currentUser != null && !token.getUser().getId().equals(currentUser.id())) {
            auditLogService.record(token.getUser(), currentUser.role().name(), "AUTH_LOGOUT",
                    "REFRESH_TOKEN", token.getFamilyId(), "DENIED", Map.of("reason", "cross_user_revoke"));
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot revoke another user's refresh token");
        }

        refreshTokenRepository.revokeFamily(token.getFamilyId(), now);
        auditLogService.record(token.getUser(), token.getUser().getRole().name(), "AUTH_LOGOUT",
                "REFRESH_TOKEN", token.getFamilyId(), "SUCCESS", Map.of());
    }

    private AuthResponse issueTokenPair(User user, UUID familyId) {
        Instant now = clock.instant();
        JwtService.IssuedAccessToken accessToken = jwtService.generateAccessToken(user);
        IssuedRefreshToken refreshToken = persistRefreshToken(user, familyId, now);

        return AuthResponse.bearer(
                accessToken.token(),
                accessToken.expiresAt(),
                refreshToken.rawToken(),
                refreshToken.entity().getExpiresAt(),
                UserResponse.from(user));
    }

    private IssuedRefreshToken persistRefreshToken(User user, UUID familyId, Instant now) {
        String rawToken = generateOpaqueToken();
        String hash = sha256Hex(rawToken);
        Instant expiresAt = now.plus(jwtProperties.refreshTokenTtl());
        RefreshToken saved = refreshTokenRepository.save(new RefreshToken(user, hash, familyId, expiresAt, now));
        return new IssuedRefreshToken(rawToken, saved);
    }

    private static String generateOpaqueToken() {
        byte[] bytes = new byte[REFRESH_TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private record IssuedRefreshToken(String rawToken, RefreshToken entity) {
    }
}
