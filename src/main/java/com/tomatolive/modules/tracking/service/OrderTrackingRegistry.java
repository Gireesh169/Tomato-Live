package com.tomatolive.modules.tracking.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.model.TrackingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages order-scoped SSE subscriptions locally on each application instance.
 * Events are strictly delivered to subscribers of the matching {@code orderId}.
 */
@Component
public class OrderTrackingRegistry {

    private static final Logger log = LoggerFactory.getLogger(OrderTrackingRegistry.class);
    private static final int MAX_SUBSCRIBERS_PER_ORDER = 20;
    private static final int MAX_TOTAL_SUBSCRIBERS = 2000;

    private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();
    private final AtomicInteger totalSubscribers = new AtomicInteger(0);
    private final TrackingProperties properties;
    private final Clock clock;

    public OrderTrackingRegistry(TrackingProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public SseEmitter register(UUID orderId) {
        CopyOnWriteArrayList<SseEmitter> bucket =
                emittersByOrder.computeIfAbsent(orderId, id -> new CopyOnWriteArrayList<>());
        if (bucket.size() >= MAX_SUBSCRIBERS_PER_ORDER || totalSubscribers.get() >= MAX_TOTAL_SUBSCRIBERS) {
            throw new AppException(HttpStatus.TOO_MANY_REQUESTS, ApiErrorCode.INTERNAL_ERROR,
                    "Tracking connection limit reached; retry shortly");
        }

        SseEmitter emitter = new SseEmitter(properties.sseTimeoutMs());
        bucket.add(emitter);
        totalSubscribers.incrementAndGet();

        Runnable cleanup = () -> remove(orderId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());
        return emitter;
    }

    public void closeOrder(UUID orderId) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.remove(orderId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            totalSubscribers.decrementAndGet();
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
                // Already completed.
            }
        }
    }

    public void sendToEmitter(UUID orderId, SseEmitter emitter, TrackingEvent event) {
        try {
            emitter.send(SseEmitter.event()
                    .id(event.eventId())
                    .name(event.type().name())
                    .data(event));
        } catch (IOException | IllegalStateException ex) {
            remove(orderId, emitter);
        }
    }

    public void broadcastToOrder(TrackingEvent event) {
        List<SseEmitter> subscribers = emittersByOrder.get(event.orderId());
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : subscribers) {
            sendToEmitter(event.orderId(), emitter, event);
        }
    }

    @Scheduled(fixedDelayString = "${app.tracking.heartbeat-interval-ms:15000}")
    public void sendHeartbeats() {
        if (emittersByOrder.isEmpty()) {
            return;
        }
        String timestamp = clock.instant().toString();
        for (Map.Entry<UUID, CopyOnWriteArrayList<SseEmitter>> entry : emittersByOrder.entrySet()) {
            UUID orderId = entry.getKey();
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event()
                            .name("heartbeat")
                            .data(Map.of("timestamp", timestamp)));
                } catch (IOException | IllegalStateException ex) {
                    remove(orderId, emitter);
                }
            }
        }
    }

    public int subscriberCount(UUID orderId) {
        List<SseEmitter> list = emittersByOrder.get(orderId);
        return list != null ? list.size() : 0;
    }

    public void remove(UUID orderId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByOrder.get(orderId);
        if (list == null) {
            return;
        }
        if (list.remove(emitter)) {
            totalSubscribers.decrementAndGet();
        }
        if (list.isEmpty()) {
            emittersByOrder.remove(orderId, list);
            log.debug("Cleaned up empty SSE subscriber bucket for orderId={}", orderId);
        }
    }
}
