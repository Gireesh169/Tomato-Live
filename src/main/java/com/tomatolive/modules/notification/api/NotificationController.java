package com.tomatolive.modules.notification.api;

import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.notification.service.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/notifications")
@Tag(name = "Notifications", description = "In-app notifications for order and delivery events")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    @Operation(summary = "List in-app notifications for the authenticated user")
    public ResponseEntity<List<NotificationService.NotificationDto>> list(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(notificationService.listForUser(principal));
    }

    @PostMapping("/{id}/read")
    @Operation(summary = "Mark an in-app notification as read")
    public ResponseEntity<NotificationService.NotificationDto> markRead(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(notificationService.markRead(id, principal));
    }
}
