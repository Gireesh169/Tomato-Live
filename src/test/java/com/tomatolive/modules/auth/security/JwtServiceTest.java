package com.tomatolive.modules.auth.security;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String VALID_SECRET = Base64.getEncoder().encodeToString(
            "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes());
    private static final String OTHER_SECRET = Base64.getEncoder().encodeToString(
            "fedcba9876543210fedcba9876543210fedcba9876543210".getBytes());
    private static final Instant BASE_TIME = Instant.parse("2026-12-24T12:00:00Z");

    private JwtService createJwtService(String secret, String issuer, Duration ttl, Instant now) {
        JwtProperties props = new JwtProperties(secret, issuer, ttl, Duration.ofDays(7));
        return new JwtService(props, Clock.fixed(now, ZoneOffset.UTC));
    }

    private User createUser(UserRole role) {
        User user = new User("alice@tomatolive.test", "$2a$04$dummyhash", "Alice Test", role);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        return user;
    }

    @Test
    void generatesAndValidatesAccessToken() {
        User user = createUser(UserRole.CUSTOMER);
        JwtService jwtService = createJwtService(VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);

        JwtService.IssuedAccessToken issued = jwtService.generateAccessToken(user);
        JwtService.AccessTokenClaims claims = jwtService.parseAndValidateAccessToken(issued.token());

        assertThat(claims.userId()).isEqualTo(user.getId());
        assertThat(claims.email()).isEqualTo(user.getEmail());
        assertThat(claims.role()).isEqualTo(UserRole.CUSTOMER);
        assertThat(claims.expiresAt()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));
    }

    @Test
    void rejectsExpiredToken() {
        User user = createUser(UserRole.CUSTOMER);
        JwtService issuer = createJwtService(VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);
        String token = issuer.generateAccessToken(user).token();

        JwtService verifierAfterExpiry = createJwtService(
                VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME.plus(Duration.ofMinutes(16)));

        assertThatThrownBy(() -> verifierAfterExpiry.parseAndValidateAccessToken(token))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.TOKEN_EXPIRED);
                });
    }

    @Test
    void rejectsTokenSignedWithWrongKey() {
        User user = createUser(UserRole.CUSTOMER);
        JwtService wrongIssuer = createJwtService(OTHER_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);
        String token = wrongIssuer.generateAccessToken(user).token();

        JwtService verifier = createJwtService(VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);

        assertThatThrownBy(() -> verifier.parseAndValidateAccessToken(token))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_TOKEN));
    }

    @Test
    void rejectsMalformedToken() {
        JwtService verifier = createJwtService(VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);

        assertThatThrownBy(() -> verifier.parseAndValidateAccessToken("not.a.jwt"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_TOKEN));
    }

    @Test
    void rejectsTokenWithWrongIssuerOrType() {
        User user = createUser(UserRole.ADMIN);
        JwtService verifier = createJwtService(VALID_SECRET, "tomato-live", Duration.ofMinutes(15), BASE_TIME);

        String wrongTypeToken = Jwts.builder()
                .issuer("tomato-live")
                .subject(user.getId().toString())
                .claim("email", user.getEmail())
                .claim("role", user.getRole().name())
                .claim("typ", "refresh")
                .issuedAt(Date.from(BASE_TIME))
                .expiration(Date.from(BASE_TIME.plus(Duration.ofMinutes(15))))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(VALID_SECRET)), Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> verifier.parseAndValidateAccessToken(wrongTypeToken))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_TOKEN));

        JwtService otherIssuer = createJwtService(VALID_SECRET, "other-service", Duration.ofMinutes(15), BASE_TIME);
        String wrongIssuerToken = otherIssuer.generateAccessToken(user).token();

        assertThatThrownBy(() -> verifier.parseAndValidateAccessToken(wrongIssuerToken))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_TOKEN));
    }

    @Test
    void rejectsWeakOrInvalidSecretAtStartup() {
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes());

        assertThatThrownBy(() -> createJwtService(shortSecret, "tomato-live", Duration.ofMinutes(15), BASE_TIME))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");

        assertThatThrownBy(() -> createJwtService("!!!not-base64!!!", "tomato-live", Duration.ofMinutes(15), BASE_TIME))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64");
    }
}
