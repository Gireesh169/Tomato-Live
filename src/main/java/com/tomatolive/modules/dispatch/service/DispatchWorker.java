package com.tomatolive.modules.dispatch.service;

import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.config.DispatchQueueConfiguration;
import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * Consumes ORDER_READY events asynchronously from the durable dispatch queue,
 * retrying transient failures via the TTL retry queue and dead-lettering after maxRetries.
 */
@Component
@ConditionalOnProperty(prefix = "app.dispatch", name = "worker-enabled", havingValue = "true", matchIfMissing = false)
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchService dispatchService;
    private final RabbitTemplate rabbitTemplate;
    private final DispatchProperties properties;

    public DispatchWorker(
            DispatchService dispatchService,
            RabbitTemplate rabbitTemplate,
            DispatchProperties properties) {
        this.dispatchService = dispatchService;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        log.info("dispatch_event=DISPATCH_WORKER_STARTED queue={} concurrency={} maxRetries={} retryDelayMs={}",
                DispatchQueueConfiguration.ORDER_READY_QUEUE,
                properties.workerConcurrency(),
                properties.maxRetries(),
                properties.retryDelayMs());
    }

    @RabbitListener(
            queues = DispatchQueueConfiguration.ORDER_READY_QUEUE,
            concurrency = "${app.dispatch.worker-concurrency:4}")
    public void handleOrderReady(
            OrderReadyEvent event,
            @Header(name = DispatchQueueConfiguration.HEADER_DISPATCH_ATTEMPT, required = false) Integer attemptHeader) {
        int attempt = attemptHeader != null ? attemptHeader : event.attempt();
        log.info("dispatch_event=ORDER_READY_CONSUMED orderId={} attempt={} traceId={}",
                event.orderId(), attempt, event.traceId());
        try {
            dispatchService.processOrderReadyEvent(new OrderReadyEvent(
                    event.orderId(), event.restaurantId(), attempt, event.occurredAt(), event.traceId()));
        } catch (Exception ex) {
            if (ex instanceof NoEligibleRiderException) {
                log.warn("dispatch_event=DISPATCH_FAILED orderId={} attempt={} errorType={} failureReason={} traceId={}",
                        event.orderId(), attempt, ex.getClass().getSimpleName(), ex.getMessage(), event.traceId());
            } else {
                log.error("dispatch_event=DISPATCH_FAILED orderId={} attempt={} errorType={} failureReason={} traceId={}",
                        event.orderId(), attempt, ex.getClass().getSimpleName(), ex.getMessage(), event.traceId(), ex);
            }
            routeToRetryOrDlq(event, attempt, ex);
        }
    }

    private void routeToRetryOrDlq(OrderReadyEvent event, int attempt, Exception cause) {
        int nextAttempt = attempt + 1;
        OrderReadyEvent updated = new OrderReadyEvent(
                event.orderId(), event.restaurantId(), nextAttempt, event.occurredAt(), event.traceId());

        MessagePostProcessor headers = msg -> {
            msg.getMessageProperties().setHeader(DispatchQueueConfiguration.HEADER_DISPATCH_ATTEMPT, nextAttempt);
            msg.getMessageProperties().setHeader("x-last-error", cause.getClass().getSimpleName());
            if (event.traceId() != null) {
                msg.getMessageProperties().setHeader("X-Trace-Id", event.traceId());
            }
            return msg;
        };

        if (nextAttempt <= properties.maxRetries()) {
            rabbitTemplate.convertAndSend(
                    DispatchQueueConfiguration.DISPATCH_DLX,
                    DispatchQueueConfiguration.ORDER_READY_RETRY_ROUTING_KEY,
                    updated,
                    headers);
            log.warn("dispatch_event=ORDER_RETRY_SCHEDULED orderId={} attempt={} nextAttempt={} reason={} traceId={}",
                    event.orderId(), attempt, nextAttempt, cause.getMessage(), event.traceId());
        } else {
            rabbitTemplate.convertAndSend(
                    DispatchQueueConfiguration.DISPATCH_DLX,
                    DispatchQueueConfiguration.ORDER_READY_DLQ_ROUTING_KEY,
                    updated,
                    headers);
            log.error("dispatch_event=ORDER_SENT_TO_DLQ orderId={} attempts={} reason={} traceId={}",
                    event.orderId(), nextAttempt, cause.getMessage(), event.traceId(), cause);
        }
    }
}
