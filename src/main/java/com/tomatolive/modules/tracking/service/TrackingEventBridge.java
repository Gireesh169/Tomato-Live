package com.tomatolive.modules.tracking.service;

import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.notification.service.NotificationService;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * Bridges committed domain transactions into real-time SSE tracking events (via Redis Pub/Sub)
 * and persisted in-app notifications. Uses AFTER_COMMIT so uncommitted rollbacks never leak.
 */
@Component
public class TrackingEventBridge {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventBridge.class);

    private final OrderTrackingService trackingService;
    private final NotificationService notificationService;
    private final AssignmentRepository assignmentRepository;

    public TrackingEventBridge(
            OrderTrackingService trackingService,
            NotificationService notificationService,
            AssignmentRepository assignmentRepository) {
        this.trackingService = trackingService;
        this.notificationService = notificationService;
        this.assignmentRepository = assignmentRepository;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderStatusChanged(TrackingDomainEvents.OrderStatusChangedEvent event) {
        try {
            trackingService.publishStatusChange(event.orderId(), event.status());
            if (event.recipientUserId() != null) {
                String contractStatus = event.status().toContractStatus();
                notificationService.createInAppNotification(
                        event.recipientUserId(),
                        event.orderId(),
                        "ORDER_" + contractStatus,
                        "Order " + contractStatus,
                        "Your order status is now " + contractStatus + ".");
            }
        } catch (Exception ex) {
            log.warn("Failed to publish tracking/notification for orderId={} status={}: {}",
                    event.orderId(), event.status(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRiderAssigned(TrackingDomainEvents.RiderAssignedEvent event) {
        try {
            trackingService.publishRiderAssigned(
                    event.orderId(), event.riderId(), event.assignmentId(), event.reassigned());
            if (event.recipientUserId() != null) {
                notificationService.createInAppNotification(
                        event.recipientUserId(),
                        event.orderId(),
                        "RIDER_ASSIGNED",
                        event.reassigned() ? "Rider reassigned" : "Rider assigned",
                        "A delivery rider has been assigned to your order.");
            }
        } catch (Exception ex) {
            log.warn("Failed to publish rider assigned tracking for orderId={}: {}",
                    event.orderId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRiderLocationUpdated(TrackingDomainEvents.RiderLocationEvent event) {
        try {
            List<RiderAssignment> active = assignmentRepository.findActiveByRiderId(event.riderId());
            for (RiderAssignment assignment : active) {
                trackingService.publishRiderLocationAndEta(
                        assignment.getOrder(),
                        event.riderId(),
                        event.latitude(),
                        event.longitude(),
                        event.recordedAt());
            }
        } catch (Exception ex) {
            log.warn("Failed to publish rider location SSE for riderId={}: {}",
                    event.riderId(), ex.getMessage());
        }
    }
}
