package com.tomatolive.common.api;

import java.time.Instant;

/**
 * Standard error response envelope shared across controllers and security handlers.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        String traceId
) {
    public static ApiErrorResponse of(int status, String code, String message, String path, String traceId) {
        return new ApiErrorResponse(Instant.now(), status, code, message, path, traceId);
    }
}
