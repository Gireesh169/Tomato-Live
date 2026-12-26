package com.tomatolive.modules.order.api.dto;

import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Order API response preserving required contract fields {@code id}, {@code status}, and {@code total}.
 */
public record OrderResponse(
        UUID id,
        String orderNumber,
        UUID customerId,
        UUID restaurantId,
        String status,
        String internalStatus,
        String paymentStatus,
        String currency,
        BigDecimal subtotal,
        BigDecimal deliveryFee,
        BigDecimal tax,
        BigDecimal discount,
        BigDecimal total,
        String deliveryAddressLine,
        String deliveryCity,
        String deliveryPostalCode,
        double deliveryLatitude,
        double deliveryLongitude,
        String customerNotes,
        List<OrderItemResponse> items,
        List<OrderTimelineEntry> timeline,
        Instant createdAt,
        Instant updatedAt
) {
    public record OrderItemResponse(
            UUID id,
            String menuItemRef,
            String itemName,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String specialInstructions
    ) {
        public static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(
                    item.getId(),
                    item.getMenuItemRef(),
                    item.getItemName(),
                    item.getQuantity(),
                    item.getUnitPrice(),
                    item.getLineTotal(),
                    item.getSpecialInstructions());
        }
    }

    public record OrderTimelineEntry(
            UUID id,
            String eventType,
            String fromStatus,
            String toStatus,
            String actorRole,
            String reason,
            Instant occurredAt
    ) {
        public static OrderTimelineEntry from(OrderEvent event) {
            return new OrderTimelineEntry(
                    event.getId(),
                    event.getEventType(),
                    event.getFromStatus(),
                    event.getToStatus(),
                    event.getActorRole(),
                    event.getReason(),
                    event.getOccurredAt());
        }
    }

    public static OrderResponse from(
            Order order,
            String paymentStatus,
            List<OrderItem> items,
            List<OrderEvent> events) {
        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCustomer().getId(),
                order.getRestaurant().getId(),
                order.getStatus().toContractStatus(),
                order.getStatus().name(),
                paymentStatus,
                order.getCurrency(),
                order.getSubtotalAmount(),
                order.getDeliveryFeeAmount(),
                order.getTaxAmount(),
                order.getDiscountAmount(),
                order.getTotalAmount(),
                order.getDeliveryAddressLine(),
                order.getDeliveryCity(),
                order.getDeliveryPostalCode(),
                order.getDeliveryLatitude(),
                order.getDeliveryLongitude(),
                order.getCustomerNotes(),
                items.stream().map(OrderItemResponse::from).toList(),
                events.stream().map(OrderTimelineEntry::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
