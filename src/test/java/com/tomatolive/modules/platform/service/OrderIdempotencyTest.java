package com.tomatolive.modules.platform.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.platform.domain.IdempotencyKey;
import com.tomatolive.modules.platform.repository.IdempotencyKeyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderIdempotencyTest {

    private static final Instant NOW = Instant.parse("2026-12-25T14:00:00Z");

    @Test
    void handlesAcquireReplayConflictAndConcurrentDuplicateKeys() {
        IdempotencyKeyRepository repo = mock(IdempotencyKeyRepository.class);
        ConcurrentHashMap<String, IdempotencyKey> store = new ConcurrentHashMap<>();

        when(repo.insertIfAbsent(any(), anyString(), anyString(), any(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    String scope = inv.getArgument(1);
                    String key = inv.getArgument(2);
                    String hash = inv.getArgument(4);
                    Instant exp = inv.getArgument(5);
                    Instant created = inv.getArgument(6);
                    IdempotencyKey entity = IdempotencyKey.inProgress(scope, key, null, hash, exp, created);
                    ReflectionTestUtils.setField(entity, "id", id);
                    return store.putIfAbsent(scope + ":" + key, entity) == null ? 1 : 0;
                });
        when(repo.findByScopeAndKeyAndOwner(anyString(), anyString(), any()))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(0) + ":" + inv.getArgument(1))));
        when(repo.findById(any()))
                .thenAnswer(inv -> {
                    UUID id = inv.getArgument(0);
                    return store.values().stream().filter(k -> id.equals(k.getId())).findFirst();
                });

        IdempotencyService service = new IdempotencyService(repo, Clock.fixed(NOW, ZoneOffset.UTC));
        UUID ownerId = UUID.randomUUID();
        String payload = "{\"restaurantId\":\"r1\",\"items\":[{\"ref\":\"m1\",\"qty\":2}]}";

        // 1. Concurrent requests with identical key: exactly 1 acquires, rest get 409 IN_PROGRESS
        AtomicInteger acquired = new AtomicInteger();
        AtomicInteger inProgress = new AtomicInteger();
        IntStream.range(0, 8).parallel().forEach(i -> {
            try {
                var res = service.acquire("order.create", "idem-1", ownerId, payload, Duration.ofHours(24));
                if (res.acquired()) {
                    acquired.incrementAndGet();
                }
            } catch (AppException ex) {
                if (ApiErrorCode.IDEMPOTENCY_IN_PROGRESS.equals(ex.getCode())) {
                    inProgress.incrementAndGet();
                } else {
                    throw ex;
                }
            }
        });
        assertThat(acquired.get()).isEqualTo(1);
        assertThat(inProgress.get()).isEqualTo(7);

        // 2. Complete & replay with identical payload returns cached response
        IdempotencyKey winner = store.get("order.create:idem-1");
        service.complete(winner.getId(), 201, "{\"orderId\":\"ord-1\"}");
        var replay = service.acquire("order.create", "idem-1", ownerId, payload, Duration.ofHours(24));
        assertThat(replay.acquired()).isFalse();
        assertThat(replay.cachedStatus()).isEqualTo(201);
        assertThat(replay.cachedBody()).isEqualTo("{\"orderId\":\"ord-1\"}");

        // 3. Same key with DIFFERENT payload fails with 409 IDEMPOTENCY_KEY_CONFLICT
        assertThatThrownBy(() -> service.acquire(
                "order.create", "idem-1", ownerId, "{\"different\":true}", Duration.ofHours(24)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.IDEMPOTENCY_KEY_CONFLICT);
                });
    }
}
