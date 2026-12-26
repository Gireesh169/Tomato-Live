package com.tomatolive.modules.rider.location;

import com.tomatolive.modules.rider.config.RiderLocationProperties;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis GEO + Lua implementation providing atomic ordering validation, live coordinates,
 * heartbeat tracking, nearest-rider queries, and race-free offline eviction.
 */
@Component
public class RedisRiderLocationStore implements RiderLocationStore {

    public static final String KEY_GEO = "riders:geo";
    public static final String KEY_HEARTBEATS = "riders:heartbeats";
    public static final String KEY_ONLINE = "riders:online";
    public static final String META_PREFIX = "rider:meta:";

    private static final DefaultRedisScript<String> INGEST_SCRIPT = new DefaultRedisScript<>("""
            local lastSeqStr = redis.call('HGET', KEYS[4], 'seq')
            local lastTsStr = redis.call('HGET', KEYS[4], 'ts')
            local newSeq = tonumber(ARGV[5])
            local newTs = tonumber(ARGV[4])
            if lastSeqStr then
              if newSeq <= tonumber(lastSeqStr) then
                return 'STALE_SEQUENCE'
              end
            end
            if lastTsStr then
              if newTs < tonumber(lastTsStr) then
                return 'OUT_OF_ORDER_TS'
              end
            end
            redis.call('GEOADD', KEYS[1], ARGV[2], ARGV[3], ARGV[1])
            redis.call('ZADD', KEYS[2], ARGV[6], ARGV[1])
            redis.call('SADD', KEYS[3], ARGV[1])
            redis.call('HSET', KEYS[4],
              'lat', ARGV[3],
              'lon', ARGV[2],
              'ts', ARGV[4],
              'seq', ARGV[5],
              'status', 'ONLINE',
              'updatedAt', ARGV[6],
              'accuracy', ARGV[8],
              'speed', ARGV[9],
              'heading', ARGV[10])
            redis.call('EXPIRE', KEYS[4], tonumber(ARGV[7]))
            return 'OK'
            """, String.class);

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> EVICT_EXPIRED_SCRIPT = new DefaultRedisScript<>("""
            local expired = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', ARGV[1], 'LIMIT', 0, tonumber(ARGV[3]))
            local evicted = {}
            for _, riderId in ipairs(expired) do
              redis.call('ZREM', KEYS[1], riderId)
              redis.call('ZREM', KEYS[2], riderId)
              redis.call('SREM', KEYS[3], riderId)
              local metaKey = ARGV[2] .. riderId
              if redis.call('EXISTS', metaKey) == 1 then
                redis.call('HSET', metaKey, 'status', 'OFFLINE')
              end
              table.insert(evicted, riderId)
            end
            return evicted
            """, List.class);

    private final StringRedisTemplate redisTemplate;
    private final long metaTtlSeconds;

    public RedisRiderLocationStore(
            StringRedisTemplate redisTemplate,
            RiderLocationProperties properties) {
        this.redisTemplate = redisTemplate;
        this.metaTtlSeconds = Math.max(180L, properties.heartbeatTimeout().toSeconds() * 3L);
    }

    @Override
    public IngestOutcome recordLocationAtomic(
            UUID riderId,
            double latitude,
            double longitude,
            long sequenceNumber,
            Instant recordedAt,
            Instant serverReceivedAt,
            BigDecimal accuracyMeters,
            BigDecimal speedMps,
            BigDecimal headingDegrees) {
        String riderKey = riderId.toString();
        List<String> keys = List.of(KEY_GEO, KEY_HEARTBEATS, KEY_ONLINE, META_PREFIX + riderKey);
        String result = redisTemplate.execute(
                INGEST_SCRIPT,
                keys,
                riderKey,
                Double.toString(longitude),
                Double.toString(latitude),
                Long.toString(recordedAt.toEpochMilli()),
                Long.toString(sequenceNumber),
                Long.toString(serverReceivedAt.toEpochMilli()),
                Long.toString(metaTtlSeconds),
                accuracyMeters != null ? accuracyMeters.toPlainString() : "",
                speedMps != null ? speedMps.toPlainString() : "",
                headingDegrees != null ? headingDegrees.toPlainString() : "");

        return switch (result != null ? result : "") {
            case "OK" -> IngestOutcome.ACCEPTED;
            case "STALE_SEQUENCE" -> IngestOutcome.STALE_SEQUENCE;
            case "OUT_OF_ORDER_TS" -> IngestOutcome.OUT_OF_ORDER_TIMESTAMP;
            default -> throw new IllegalStateException("Unexpected Redis Lua script response: " + result);
        };
    }

    @Override
    public List<NearbyRider> findNearbyOnlineRiders(
            double latitude,
            double longitude,
            double radiusMeters,
            int limit,
            Instant minHeartbeatAt) {
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(limit);

        Circle area = new Circle(
                new Point(longitude, latitude),
                new Distance(radiusMeters, RedisGeoCommands.DistanceUnit.METERS));
        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(KEY_GEO, area, args);

        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        double minScore = minHeartbeatAt.toEpochMilli();
        List<NearbyRider> nearby = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> entry : results.getContent()) {
            String member = entry.getContent().getName();
            Double heartbeatScore = redisTemplate.opsForZSet().score(KEY_HEARTBEATS, member);
            if (heartbeatScore == null || heartbeatScore < minScore) {
                continue;
            }
            Point point = entry.getContent().getPoint();
            double distanceMeters = entry.getDistance() != null ? entry.getDistance().getValue() : 0.0;
            nearby.add(new NearbyRider(UUID.fromString(member), point.getY(), point.getX(), distanceMeters));
        }
        return nearby;
    }

    @Override
    public List<UUID> evictExpiredRiders(Instant cutoff, int maxBatch) {
        List<?> raw = redisTemplate.execute(
                EVICT_EXPIRED_SCRIPT,
                List.of(KEY_GEO, KEY_HEARTBEATS, KEY_ONLINE),
                Long.toString(cutoff.toEpochMilli()),
                META_PREFIX,
                Integer.toString(maxBatch));
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<UUID> evicted = new ArrayList<>(raw.size());
        for (Object item : raw) {
            evicted.add(UUID.fromString(item.toString()));
        }
        return evicted;
    }

    @Override
    public void removeRider(UUID riderId) {
        String member = riderId.toString();
        redisTemplate.opsForGeo().remove(KEY_GEO, member);
        redisTemplate.opsForZSet().remove(KEY_HEARTBEATS, member);
        redisTemplate.opsForSet().remove(KEY_ONLINE, member);
        String metaKey = META_PREFIX + member;
        if (Boolean.TRUE.equals(redisTemplate.hasKey(metaKey))) {
            redisTemplate.opsForHash().put(metaKey, "status", "OFFLINE");
        }
    }

    @Override
    public Optional<LiveRiderSnapshot> getSnapshot(UUID riderId) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(META_PREFIX + riderId);
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new LiveRiderSnapshot(
                riderId,
                Double.parseDouble(entries.get("lat").toString()),
                Double.parseDouble(entries.get("lon").toString()),
                Long.parseLong(entries.get("seq").toString()),
                Instant.ofEpochMilli(Long.parseLong(entries.get("ts").toString())),
                Instant.ofEpochMilli(Long.parseLong(entries.get("updatedAt").toString())),
                entries.get("status").toString()));
    }
}
