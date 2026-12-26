package com.tomatolive.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitMqConfig {

    private static final Logger log = LoggerFactory.getLogger(RabbitMqConfig.class);

    @Bean
    public MessageConverter jackson2JsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    /**
     * Registers publisher confirm and mandatory return callbacks on the shared RabbitTemplate
     * so broker NACKs and unroutable messages are surfaced via structured logs and metrics.
     */
    @Bean
    public ApplicationRunner rabbitTemplateCallbacksInitializer(
            RabbitTemplate rabbitTemplate,
            MeterRegistry meterRegistry) {
        return args -> {
            Counter confirmed = Counter.builder("tomato.rabbitmq.publisher.confirms")
                    .tag("ack", "true")
                    .register(meterRegistry);
            Counter nacked = Counter.builder("tomato.rabbitmq.publisher.confirms")
                    .tag("ack", "false")
                    .register(meterRegistry);
            Counter returned = Counter.builder("tomato.rabbitmq.publisher.returns")
                    .register(meterRegistry);

            rabbitTemplate.setConfirmCallback((correlationData, ack, cause) -> {
                String id = correlationData != null ? correlationData.getId() : "none";
                if (ack) {
                    confirmed.increment();
                } else {
                    nacked.increment();
                    log.error("rabbitmq_publisher_nack correlationId={} cause={}", id, cause);
                }
            });

            rabbitTemplate.setReturnsCallback(ret -> {
                returned.increment();
                log.error("rabbitmq_publisher_return exchange={} routingKey={} replyCode={} replyText={}",
                        ret.getExchange(), ret.getRoutingKey(), ret.getReplyCode(), ret.getReplyText());
            });
        };
    }
}
