package com.tomatolive.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Development-only RabbitMQ topology for verifying broker connectivity independently
 * from the business dispatch queues in {@code DispatchQueueConfiguration}.
 */
@Configuration
@Profile("dev")
public class DevRabbitMqConnectivityConfig {

    public static final String TEST_EXCHANGE = "tomato.events";
    public static final String TEST_QUEUE = "tomato.connection.test";
    public static final String TEST_ROUTING_KEY = "tomato.connection.test";

    @Bean
    public DirectExchange tomatoEventsExchange() {
        return new DirectExchange(TEST_EXCHANGE, true, false);
    }

    @Bean
    public Queue tomatoConnectionTestQueue() {
        return QueueBuilder.durable(TEST_QUEUE).build();
    }

    @Bean
    public Binding tomatoConnectionTestBinding(Queue tomatoConnectionTestQueue, DirectExchange tomatoEventsExchange) {
        return BindingBuilder.bind(tomatoConnectionTestQueue)
                .to(tomatoEventsExchange)
                .with(TEST_ROUTING_KEY);
    }
}
