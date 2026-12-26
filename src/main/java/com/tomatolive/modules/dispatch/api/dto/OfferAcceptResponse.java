package com.tomatolive.modules.dispatch.api.dto;

import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;

import java.time.Instant;
import java.util.UUID;

public record OfferAcceptResponse(
        UUID offerId,
        UUID orderId,
        UUID riderId,
        UUID assignmentId,
        DispatchOfferStatus offerStatus,
        RiderAssignmentStatus assignmentStatus,
        Instant acceptedAt,
        boolean idempotentReplay
) {
}
