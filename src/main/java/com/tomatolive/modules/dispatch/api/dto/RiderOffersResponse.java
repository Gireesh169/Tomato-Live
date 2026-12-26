package com.tomatolive.modules.dispatch.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

/**
 * Exact evaluation API contract for {@code GET /api/riders/{id}/offers}:
 * {@code {"offers":[{"offer_id":"...","order_id":"..."}]}}.
 */
public record RiderOffersResponse(
        List<OfferItem> offers
) {
    public record OfferItem(
            @JsonProperty("offer_id")
            UUID offerId,

            @JsonProperty("order_id")
            UUID orderId
    ) {
        public static OfferItem from(OfferResponse offer) {
            return new OfferItem(offer.offerId(), offer.orderId());
        }
    }

    public static RiderOffersResponse from(List<OfferResponse> offers) {
        return new RiderOffersResponse(offers.stream().map(OfferItem::from).toList());
    }
}
