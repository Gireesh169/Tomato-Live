package com.tomatolive.modules.tracking.config;

import com.tomatolive.modules.tracking.pubsub.RedisTrackingEventPublisher;
import com.tomatolive.modules.tracking.pubsub.TrackingRedisSubscriber;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
public class TrackingRedisConfig {

    @Bean
    public RedisMessageListenerContainer trackingRedisListenerContainer(
            RedisConnectionFactory connectionFactory,
            TrackingRedisSubscriber subscriber) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, new PatternTopic(RedisTrackingEventPublisher.CHANNEL_PREFIX + "*"));
        return container;
    }
}
