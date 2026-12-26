package com.tomatolive.modules.dispatch.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface RiderNotificationPort {

    void notifyOfferCreated(
            UUID riderId,
            UUID orderId,
            UUID offerId,
            Integer distanceMeters,
            BigDecimal estimatedPayout,
            String currency,
            Instant expiresAt,
            String traceId);
}
