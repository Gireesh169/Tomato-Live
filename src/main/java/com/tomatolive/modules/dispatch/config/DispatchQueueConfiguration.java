package com.tomatolive.modules.dispatch.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DispatchQueueConfiguration {

    public static final String DISPATCH_EXCHANGE = "tomato.dispatch.exchange";
    public static final String DISPATCH_DLX = "tomato.dispatch.dlx";

    public static final String ORDER_READY_ROUTING_KEY = "order.ready";
    public static final String ORDER_READY_RETRY_ROUTING_KEY = "order.ready.retry";
    public static final String ORDER_READY_DLQ_ROUTING_KEY = "order.ready.dlq";

    public static final String ORDER_READY_QUEUE = "tomato.dispatch.order-ready.queue";
    public static final String ORDER_READY_RETRY_QUEUE = "tomato.dispatch.order-ready.retry.queue";
    public static final String ORDER_READY_DLQ = "tomato.dispatch.order-ready.dlq";

    public static final String HEADER_DISPATCH_ATTEMPT = "x-dispatch-attempt";

    @Bean
    public TopicExchange dispatchExchange() {
        return new TopicExchange(DISPATCH_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange dispatchDeadLetterExchange() {
        return new DirectExchange(DISPATCH_DLX, true, false);
    }

    @Bean
    public Queue orderReadyQueue() {
        return QueueBuilder.durable(ORDER_READY_QUEUE)
                .withArgument("x-dead-letter-exchange", DISPATCH_DLX)
                .withArgument("x-dead-letter-routing-key", ORDER_READY_DLQ_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue orderReadyRetryQueue(DispatchProperties properties) {
        return QueueBuilder.durable(ORDER_READY_RETRY_QUEUE)
                .withArgument("x-message-ttl", properties.retryDelayMs())
                .withArgument("x-dead-letter-exchange", DISPATCH_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", ORDER_READY_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue orderReadyDeadLetterQueue() {
        return QueueBuilder.durable(ORDER_READY_DLQ).build();
    }

    @Bean
    public Binding orderReadyBinding(Queue orderReadyQueue, TopicExchange dispatchExchange) {
        return BindingBuilder.bind(orderReadyQueue).to(dispatchExchange).with(ORDER_READY_ROUTING_KEY);
    }

    @Bean
    public Binding orderReadyRetryBinding(Queue orderReadyRetryQueue, DirectExchange dispatchDeadLetterExchange) {
        return BindingBuilder.bind(orderReadyRetryQueue)
                .to(dispatchDeadLetterExchange)
                .with(ORDER_READY_RETRY_ROUTING_KEY);
    }

    @Bean
    public Binding orderReadyDlqBinding(Queue orderReadyDeadLetterQueue, DirectExchange dispatchDeadLetterExchange) {
        return BindingBuilder.bind(orderReadyDeadLetterQueue)
                .to(dispatchDeadLetterExchange)
                .with(ORDER_READY_DLQ_ROUTING_KEY);
    }
}
