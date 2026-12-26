package com.tomatolive.modules.dispatch.api;

import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.api.dto.OfferAcceptResponse;
import com.tomatolive.modules.dispatch.api.dto.OfferResponse;
import com.tomatolive.modules.dispatch.api.dto.RiderOffersResponse;
import com.tomatolive.modules.dispatch.service.OfferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/riders/{id}/offers")
@Tag(name = "Dispatch Offers", description = "Rider delivery offer retrieval, acceptance, and rejection")
public class OfferController {

    private final OfferService offerService;

    public OfferController(OfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping
    @Operation(summary = "List active pending offers (or full history) for the authenticated rider")
    public ResponseEntity<RiderOffersResponse> getOffers(
            @PathVariable("id") UUID riderId,
            @RequestParam(name = "includeHistory", defaultValue = "false") boolean includeHistory,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(RiderOffersResponse.from(
                offerService.getRiderOffers(riderId, currentUser, includeHistory)));
    }

    @PostMapping("/{offerId}/accept")
    @Operation(summary = "Idempotently accept a pending delivery offer before expiry")
    public ResponseEntity<OfferAcceptResponse> acceptOffer(
            @PathVariable("id") UUID riderId,
            @PathVariable("offerId") UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest request) {
        return ResponseEntity.ok(offerService.acceptOffer(
                riderId, offerId, currentUser, TraceIdFilter.currentTraceId(request)));
    }

    @PostMapping("/{offerId}/reject")
    @Operation(summary = "Reject a pending delivery offer and release rider capacity")
    public ResponseEntity<OfferResponse> rejectOffer(
            @PathVariable("id") UUID riderId,
            @PathVariable("offerId") UUID offerId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest request) {
        return ResponseEntity.ok(offerService.rejectOffer(
                riderId, offerId, currentUser, TraceIdFilter.currentTraceId(request)));
    }
}
