package com.tomatolive.modules.tracking.pubsub;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.tracking.model.TrackingEvent;
import com.tomatolive.modules.tracking.service.OrderTrackingRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
public class TrackingRedisSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(TrackingRedisSubscriber.class);

    private final ObjectMapper objectMapper;
    private final OrderTrackingRegistry registry;

    public TrackingRedisSubscriber(ObjectMapper objectMapper, OrderTrackingRegistry registry) {
        this.objectMapper = objectMapper;
        this.registry = registry;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            TrackingEvent event = objectMapper.readValue(body, TrackingEvent.class);
            registry.broadcastToOrder(event);
        } catch (Exception ex) {
            log.warn("Failed to parse tracking event received from Redis Pub/Sub", ex);
        }
    }
}
