package com.tomatolive.modules.dispatch.api.dto;

import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OfferResponse(
        UUID offerId,
        UUID orderId,
        UUID riderId,
        DispatchOfferStatus status,
        Integer distanceMeters,
        BigDecimal estimatedPayoutAmount,
        String currency,
        Instant offeredAt,
        Instant expiresAt,
        Instant respondedAt
) {
    public static OfferResponse from(DispatchOffer offer) {
        return new OfferResponse(
                offer.getId(),
                offer.getOrder().getId(),
                offer.getRider().getId(),
                offer.getStatus(),
                offer.getDistanceMeters(),
                offer.getEstimatedPayoutAmount(),
                offer.getCurrency(),
                offer.getOfferedAt(),
                offer.getExpiresAt(),
                offer.getRespondedAt());
    }
}
