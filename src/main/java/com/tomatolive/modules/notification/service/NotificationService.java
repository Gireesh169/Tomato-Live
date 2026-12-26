package com.tomatolive.modules.notification.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.notification.domain.Notification;
import com.tomatolive.modules.notification.repository.NotificationRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.repository.OrderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * In-app notification service. Does not pretend SMS, email, or push notifications are sent.
 */
@Service
public class NotificationService {

    public record NotificationDto(
            UUID id,
            UUID orderId,
            String eventType,
            String title,
            String message,
            Instant readAt,
            Instant createdAt
    ) {
        public static NotificationDto from(Notification n) {
            return new NotificationDto(
                    n.getId(),
                    n.getOrder() != null ? n.getOrder().getId() : null,
                    n.getEventType(),
                    n.getTitle(),
                    n.getMessage(),
                    n.getReadAt(),
                    n.getCreatedAt());
        }
    }

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final Clock clock;

    public NotificationService(
            NotificationRepository notificationRepository,
            UserRepository userRepository,
            OrderRepository orderRepository,
            Clock clock) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.orderRepository = orderRepository;
        this.clock = clock;
    }

    @Transactional
    public void createInAppNotification(UUID recipientUserId, UUID orderId, String eventType, String title, String message) {
        User recipient = userRepository.getReferenceById(recipientUserId);
        Order order = orderId != null ? orderRepository.getReferenceById(orderId) : null;
        notificationRepository.save(new Notification(recipient, order, eventType, title, message, clock.instant()));
    }

    @Transactional(readOnly = true)
    public List<NotificationDto> listForUser(AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return notificationRepository.findByRecipientUserIdOrderByCreatedAtDesc(principal.id()).stream()
                .map(NotificationDto::from)
                .toList();
    }

    @Transactional
    public NotificationDto markRead(UUID notificationId, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.VALIDATION_ERROR,
                        "Notification not found"));
        if (principal.role() != UserRole.ADMIN
                && !notification.getRecipientUser().getId().equals(principal.id())) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot modify another user's notification");
        }
        notification.markRead(clock.instant());
        return NotificationDto.from(notification);
    }
}
