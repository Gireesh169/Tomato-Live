package com.tomatolive.modules.tracking.pubsub;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.model.TrackingEvent;
import com.tomatolive.modules.tracking.model.TrackingEventType;
import com.tomatolive.modules.tracking.service.OrderTrackingRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes order-specific tracking events through Redis Pub/Sub so multiple application
 * instances deliver updates only to subscribers of that exact order, while keeping a bounded
 * replay buffer in Redis for {@code Last-Event-ID} reconnects.
 */
@Component
public class RedisTrackingEventPublisher implements TrackingEventPublisher {

    public static final String CHANNEL_PREFIX = "order:track:";
    public static final String HISTORY_PREFIX = "order:track:history:";
    private static final Logger log = LoggerFactory.getLogger(RedisTrackingEventPublisher.class);
    private static final AtomicLong SEQUENCE = new AtomicLong(0);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final TrackingProperties properties;
    private final OrderTrackingRegistry localRegistry;
    private final Clock clock;

    public RedisTrackingEventPublisher(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            TrackingProperties properties,
            OrderTrackingRegistry localRegistry,
            Clock clock) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.localRegistry = localRegistry;
        this.clock = clock;
    }

    @Override
    public TrackingEvent publish(UUID orderId, TrackingEventType type, Map<String, Object> data) {
        Instant now = clock.instant();
        String eventId = now.toEpochMilli() + "-" + SEQUENCE.incrementAndGet();
        TrackingEvent event = new TrackingEvent(eventId, orderId, type, now, data != null ? data : Map.of());

        String json = serialize(event);
        String historyKey = HISTORY_PREFIX + orderId;
        String channel = CHANNEL_PREFIX + orderId;

        try {
            redisTemplate.opsForList().rightPush(historyKey, json);
            redisTemplate.opsForList().trim(historyKey, -properties.replayBufferSize(), -1);
            redisTemplate.expire(historyKey, properties.replayTtl());
            redisTemplate.convertAndSend(channel, json);
        } catch (DataAccessException ex) {
            log.warn("Redis Pub/Sub unavailable for orderId={}; falling back to local SSE delivery", orderId, ex);
            localRegistry.broadcastToOrder(event);
        }
        return event;
    }

    @Override
    public List<TrackingEvent> getEventsAfter(UUID orderId, String lastEventId) {
        if (lastEventId == null || lastEventId.isBlank()) {
            return List.of();
        }
        try {
            List<String> rawEvents = redisTemplate.opsForList().range(HISTORY_PREFIX + orderId, 0, -1);
            if (rawEvents == null || rawEvents.isEmpty()) {
                return List.of();
            }

            List<TrackingEvent> missed = new ArrayList<>();
            boolean foundLast = false;
            for (String raw : rawEvents) {
                TrackingEvent event = objectMapper.readValue(raw, TrackingEvent.class);
                if (foundLast) {
                    missed.add(event);
                } else if (lastEventId.equals(event.eventId())) {
                    foundLast = true;
                }
            }
            return foundLast ? missed : List.of();
        } catch (Exception ex) {
            log.warn("Failed to read replay buffer for orderId={} lastEventId={}", orderId, lastEventId, ex);
            return List.of();
        }
    }

    private String serialize(TrackingEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize tracking event", ex);
        }
    }
}
