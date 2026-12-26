package com.tomatolive.modules.platform.repository;

import com.tomatolive.modules.platform.domain.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {

    @Query("""
            SELECT k FROM IdempotencyKey k
             WHERE k.scope = :scope
               AND k.idempotencyKey = :key
               AND ((:ownerUserId IS NULL AND k.ownerUser IS NULL) OR k.ownerUser.id = :ownerUserId)
            """)
    Optional<IdempotencyKey> findByScopeAndKeyAndOwner(
            @Param("scope") String scope,
            @Param("key") String key,
            @Param("ownerUserId") UUID ownerUserId);

    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (
                id, scope, idempotency_key, owner_user_id, request_hash, status, expires_at, created_at, updated_at
            )
            VALUES (
                :id, :scope, :key, :ownerUserId, :requestHash, 'IN_PROGRESS', :expiresAt, :now, :now
            )
            ON CONFLICT (scope, idempotency_key, owner_user_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("scope") String scope,
            @Param("key") String key,
            @Param("ownerUserId") UUID ownerUserId,
            @Param("requestHash") String requestHash,
            @Param("expiresAt") Instant expiresAt,
            @Param("now") Instant now);
}
