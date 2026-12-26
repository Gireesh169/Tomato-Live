package com.tomatolive.modules.order.domain;

import java.util.Locale;

public enum OrderStatus {
    PENDING_PAYMENT,
    CONFIRMED,
    PREPARING,
    READY_FOR_PICKUP,
    OUT_FOR_DELIVERY,
    DELIVERED,
    CANCELLED,
    REJECTED,
    FAILED;

    /**
     * Maps both internal database statuses and challenge contract aliases
     * (PLACED -> PENDING_PAYMENT, ACCEPTED -> CONFIRMED, READY -> READY_FOR_PICKUP,
     * PICKED_UP -> OUT_FOR_DELIVERY) to the canonical {@link OrderStatus}.
     */
    public static OrderStatus parseContractStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Order status must not be blank");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "PLACED", "PENDING_PAYMENT" -> PENDING_PAYMENT;
            case "ACCEPTED", "CONFIRMED" -> CONFIRMED;
            case "PREPARING" -> PREPARING;
            case "READY", "READY_FOR_PICKUP" -> READY_FOR_PICKUP;
            case "PICKED_UP", "OUT_FOR_DELIVERY" -> OUT_FOR_DELIVERY;
            case "DELIVERED" -> DELIVERED;
            case "CANCELLED" -> CANCELLED;
            case "REJECTED" -> REJECTED;
            case "FAILED" -> FAILED;
            default -> throw new IllegalArgumentException("Unsupported order status: " + raw);
        };
    }

    public String toContractStatus() {
        return switch (this) {
            case PENDING_PAYMENT -> "PLACED";
            case CONFIRMED -> "ACCEPTED";
            case PREPARING -> "PREPARING";
            case READY_FOR_PICKUP -> "READY";
            case OUT_FOR_DELIVERY -> "PICKED_UP";
            case DELIVERED -> "DELIVERED";
            case CANCELLED -> "CANCELLED";
            case REJECTED -> "REJECTED";
            case FAILED -> "FAILED";
        };
    }
}
