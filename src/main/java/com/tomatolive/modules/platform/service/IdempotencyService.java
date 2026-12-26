package com.tomatolive.modules.platform.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.platform.domain.IdempotencyKey;
import com.tomatolive.modules.platform.domain.IdempotencyStatus;
import com.tomatolive.modules.platform.repository.IdempotencyKeyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Atomic idempotency-key guard for mutation endpoints (e.g., order creation).
 */
@Service
public class IdempotencyService {

    public record ReservationResult(
            boolean acquired,
            UUID recordId,
            Integer cachedStatus,
            String cachedBody
    ) {
    }

    private final IdempotencyKeyRepository repository;
    private final Clock clock;

    public IdempotencyService(IdempotencyKeyRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public ReservationResult acquire(String scope, String key, UUID ownerUserId, String canonicalPayload, Duration ttl) {
        Instant now = clock.instant();
        String requestHash = sha256Hex(canonicalPayload);
        UUID recordId = UUID.randomUUID();

        int inserted = repository.insertIfAbsent(recordId, scope, key, ownerUserId, requestHash, now.plus(ttl), now);
        if (inserted == 1) {
            return new ReservationResult(true, recordId, null, null);
        }

        IdempotencyKey existing = repository.findByScopeAndKeyAndOwner(scope, key, ownerUserId)
                .orElseThrow(() -> new AppException(HttpStatus.CONFLICT, ApiErrorCode.IDEMPOTENCY_IN_PROGRESS,
                        "Idempotency key conflict; retry shortly"));

        if (!requestHash.equals(existing.getRequestHash())) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.IDEMPOTENCY_KEY_CONFLICT,
                    "Idempotency-Key was already used with a different request payload");
        }

        if (existing.getStatus() == IdempotencyStatus.IN_PROGRESS) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.IDEMPOTENCY_IN_PROGRESS,
                    "A request with this Idempotency-Key is currently being processed");
        }

        return new ReservationResult(false, existing.getId(), existing.getResponseStatus(), existing.getResponseBody());
    }

    @Transactional
    public void complete(UUID recordId, int status, String responseBodyJson) {
        Instant now = clock.instant();
        repository.findById(recordId).ifPresent(k -> k.markCompleted(status, responseBodyJson, now));
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
