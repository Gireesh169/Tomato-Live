package com.tomatolive.modules.dispatch.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Structured log-backed notification adapter. Replace or decorate with push/WebSocket delivery
 * in the real-time notification phase.
 */
@Component
public class LoggingRiderNotificationAdapter implements RiderNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingRiderNotificationAdapter.class);

    @Override
    public void notifyOfferCreated(
            UUID riderId,
            UUID orderId,
            UUID offerId,
            Integer distanceMeters,
            BigDecimal estimatedPayout,
            String currency,
            Instant expiresAt,
            String traceId) {
        log.info("dispatch_event=RIDER_OFFER_NOTIFIED riderId={} orderId={} offerId={} distanceMeters={} payout={} currency={} expiresAt={} traceId={}",
                riderId, orderId, offerId, distanceMeters, estimatedPayout, currency, expiresAt, traceId);
    }
}
