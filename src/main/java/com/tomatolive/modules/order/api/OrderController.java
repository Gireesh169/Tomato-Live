package com.tomatolive.modules.order.api;

import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.api.dto.CreateOrderRequest;
import com.tomatolive.modules.order.api.dto.OrderResponse;
import com.tomatolive.modules.order.api.dto.UpdateOrderStatusRequest;
import com.tomatolive.modules.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Tag(name = "Orders", description = "Idempotent order creation, retrieval, listing, and lifecycle transitions")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping("/api/admin/orders")
    @Operation(summary = "List platform orders for administrators with pagination")
    public ResponseEntity<Page<OrderResponse>> listAdminOrders(
            Pageable pageable,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(orderService.listAdminOrders(pageable, principal));
    }

    @PostMapping("/api/orders")
    @Operation(summary = "Create an order with server-side pricing and Idempotency-Key")
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal,
            HttpServletRequest httpRequest) {
        OrderService.CreationResult result = orderService.createOrder(
                request, idempotencyKey, principal, TraceIdFilter.currentTraceId(httpRequest));
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.response());
    }

    @GetMapping("/api/orders/{id}")
    @Operation(summary = "Get order details and immutable timeline")
    public ResponseEntity<OrderResponse> getOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(orderService.getOrder(id, principal));
    }

    @PostMapping("/api/orders/{id}/status")
    @Operation(summary = "Transition order status via validated state machine and role authorization")
    public ResponseEntity<OrderResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateOrderStatusRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(orderService.updateStatus(
                id, request, principal, TraceIdFilter.currentTraceId(httpRequest)));
    }

    @GetMapping("/api/customers/{id}/orders")
    @Operation(summary = "List orders for a customer")
    public ResponseEntity<List<OrderResponse>> listCustomerOrders(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(orderService.listCustomerOrders(id, principal));
    }

    @GetMapping("/api/restaurants/{id}/orders")
    @Operation(summary = "List orders for a restaurant")
    public ResponseEntity<List<OrderResponse>> listRestaurantOrders(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(orderService.listRestaurantOrders(id, principal));
    }
}
