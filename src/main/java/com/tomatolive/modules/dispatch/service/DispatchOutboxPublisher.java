package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.config.DispatchQueueConfiguration;
import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Claims pending ORDER_READY outbox events using PostgreSQL FOR UPDATE SKIP LOCKED
 * and publishes them durably to RabbitMQ with exponential backoff and dead-lettering.
 */
@Component
@ConditionalOnProperty(prefix = "app.dispatch", name = "worker-enabled", havingValue = "true", matchIfMissing = false)
public class DispatchOutboxPublisher {

    public static final String EVENT_ORDER_READY = "order.ready";
    private static final Logger log = LoggerFactory.getLogger(DispatchOutboxPublisher.class);

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final DispatchProperties properties;
    private final Clock clock;

    public DispatchOutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            DispatchProperties properties,
            Clock clock) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.outbox.poll-interval-ms:1000}")
    @Transactional
    public int publishPendingOrderReadyEvents() {
        Instant now = clock.instant();
        List<OutboxEvent> batch = outboxEventRepository.claimReadyEvents(
                EVENT_ORDER_READY, now, properties.outbox().batchSize());

        if (!batch.isEmpty()) {
            log.info("dispatch_event=OUTBOX_EVENT_CLAIMED eventType={} claimedCount={}", EVENT_ORDER_READY, batch.size());
        }

        int published = 0;
        for (OutboxEvent event : batch) {
            try {
                OrderReadyEvent payload = objectMapper.readValue(event.getPayload(), OrderReadyEvent.class);
                MessagePostProcessor headers = msg -> {
                    msg.getMessageProperties().setMessageId(event.getId().toString());
                    msg.getMessageProperties().setHeader(DispatchQueueConfiguration.HEADER_DISPATCH_ATTEMPT,
                            payload.attempt());
                    if (payload.traceId() != null) {
                        msg.getMessageProperties().setHeader("X-Trace-Id", payload.traceId());
                    }
                    return msg;
                };

                rabbitTemplate.convertAndSend(
                        DispatchQueueConfiguration.DISPATCH_EXCHANGE,
                        DispatchQueueConfiguration.ORDER_READY_ROUTING_KEY,
                        payload,
                        headers);

                event.markPublished(now);
                published++;
                log.info("dispatch_event=OUTBOX_EVENT_PUBLISHED outboxId={} orderId={} attempt={} traceId={}",
                        event.getId(), payload.orderId(), payload.attempt(), payload.traceId());
            } catch (Exception ex) {
                long backoffMs = computeBackoffMs(event.getAttemptCount());
                Instant nextAttempt = now.plusMillis(backoffMs);
                event.markRetryOrDeadLetter(ex.getMessage(), nextAttempt, properties.outbox().maxAttempts());
                log.warn("dispatch_event=OUTBOX_PUBLISH_FAILED outboxId={} attemptCount={} status={} failureReason={} nextAttemptAt={}",
                        event.getId(), event.getAttemptCount(), event.getStatus(), ex.getMessage(), nextAttempt, ex);
            }
        }
        return published;
    }

    private long computeBackoffMs(int attemptCount) {
        long base = properties.outbox().baseBackoffMs();
        long multiplier = 1L << Math.min(attemptCount, 6);
        return Math.min(base * multiplier, 60_000L);
    }
}
