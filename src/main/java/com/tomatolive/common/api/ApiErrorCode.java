package com.tomatolive.common.api;

public final class ApiErrorCode {

    public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    public static final String MALFORMED_REQUEST = "MALFORMED_REQUEST";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String ACCESS_DENIED = "ACCESS_DENIED";
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String EMAIL_ALREADY_EXISTS = "EMAIL_ALREADY_EXISTS";
    public static final String ACCOUNT_DISABLED = "ACCOUNT_DISABLED";

    public static final String INVALID_TOKEN = "INVALID_TOKEN";
    public static final String TOKEN_EXPIRED = "TOKEN_EXPIRED";
    public static final String INVALID_REFRESH_TOKEN = "INVALID_REFRESH_TOKEN";
    public static final String REFRESH_TOKEN_EXPIRED = "REFRESH_TOKEN_EXPIRED";
    public static final String REFRESH_TOKEN_REVOKED = "REFRESH_TOKEN_REVOKED";

    public static final String INVALID_WEBHOOK_SIGNATURE = "INVALID_WEBHOOK_SIGNATURE";
    public static final String WEBHOOK_TIMESTAMP_EXPIRED = "WEBHOOK_TIMESTAMP_EXPIRED";
    public static final String WEBHOOK_PAYLOAD_INVALID = "WEBHOOK_PAYLOAD_INVALID";
    public static final String WEBHOOK_PAYLOAD_TOO_LARGE = "WEBHOOK_PAYLOAD_TOO_LARGE";
    public static final String ORDER_NOT_FOUND = "ORDER_NOT_FOUND";
    public static final String PAYMENT_AMOUNT_MISMATCH = "PAYMENT_AMOUNT_MISMATCH";
    public static final String PAYMENT_CURRENCY_MISMATCH = "PAYMENT_CURRENCY_MISMATCH";
    public static final String PAYMENT_NOT_CONFIGURED = "PAYMENT_NOT_CONFIGURED";

    public static final String RIDER_NOT_FOUND = "RIDER_NOT_FOUND";
    public static final String STALE_LOCATION_SEQUENCE = "STALE_LOCATION_SEQUENCE";
    public static final String OUT_OF_ORDER_LOCATION = "OUT_OF_ORDER_LOCATION";
    public static final String LOCATION_TIMESTAMP_INVALID = "LOCATION_TIMESTAMP_INVALID";
    public static final String LOCATION_STORE_UNAVAILABLE = "LOCATION_STORE_UNAVAILABLE";

    public static final String OFFER_NOT_FOUND = "OFFER_NOT_FOUND";
    public static final String OFFER_EXPIRED = "OFFER_EXPIRED";
    public static final String OFFER_NOT_PENDING = "OFFER_NOT_PENDING";
    public static final String ORDER_ALREADY_ASSIGNED = "ORDER_ALREADY_ASSIGNED";
    public static final String ORDER_NOT_READY = "ORDER_NOT_READY";
    public static final String INVALID_ORDER_TRANSITION = "INVALID_ORDER_TRANSITION";
    public static final String IDEMPOTENCY_KEY_CONFLICT = "IDEMPOTENCY_KEY_CONFLICT";
    public static final String IDEMPOTENCY_IN_PROGRESS = "IDEMPOTENCY_IN_PROGRESS";
    public static final String CUSTOMER_NOT_FOUND = "CUSTOMER_NOT_FOUND";
    public static final String RESTAURANT_NOT_FOUND = "RESTAURANT_NOT_FOUND";
    public static final String MENU_ITEM_NOT_FOUND = "MENU_ITEM_NOT_FOUND";
    public static final String PAYMENT_REQUIRED = "PAYMENT_REQUIRED";

    private ApiErrorCode() {
    }
}
