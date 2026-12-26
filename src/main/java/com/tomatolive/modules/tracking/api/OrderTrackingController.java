package com.tomatolive.modules.tracking.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.tracking.service.OrderTrackingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Order Tracking", description = "Order-specific real-time Server-Sent Events tracking")
public class OrderTrackingController {

    private final OrderTrackingService trackingService;

    public OrderTrackingController(OrderTrackingService trackingService) {
        this.trackingService = trackingService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Subscribe to real-time SSE tracking updates for an order")
    public SseEmitter trackOrder(
            @PathVariable("id") UUID orderId,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return trackingService.subscribe(orderId, currentUser, lastEventId);
    }
}
