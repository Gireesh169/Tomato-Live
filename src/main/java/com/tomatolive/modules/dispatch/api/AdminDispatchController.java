package com.tomatolive.modules.dispatch.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.service.DispatchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/dispatch")
@Tag(name = "Admin Dispatch", description = "Administrative dispatch diagnostics and safe order re-dispatch")
public class AdminDispatchController {

    private final DispatchService dispatchService;

    public AdminDispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @PostMapping("/orders/{orderId}/retry")
    @Operation(summary = "Re-enqueue a READY_FOR_PICKUP order with no active assignment or offer for dispatch")
    public ResponseEntity<Map<String, Object>> retryOrderDispatch(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser principal,
            HttpServletRequest request) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() != UserRole.ADMIN) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Only administrators can retry order dispatch");
        }
        String traceId = TraceIdFilter.currentTraceId(request);
        boolean enqueued = dispatchService.retryDispatchIfEligible(orderId, traceId);
        if (!enqueued) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "orderId", orderId.toString(),
                    "enqueued", false,
                    "reason", "Order is not READY_FOR_PICKUP or already has an active assignment/pending offer"));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "orderId", orderId.toString(),
                "enqueued", true,
                "traceId", traceId != null ? traceId : ""));
    }
}
