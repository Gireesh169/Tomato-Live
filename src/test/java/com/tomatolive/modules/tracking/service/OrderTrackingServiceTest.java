package com.tomatolive.modules.tracking.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.tracking.config.TrackingProperties;
import com.tomatolive.modules.tracking.eta.EtaService;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import com.tomatolive.modules.tracking.model.TrackingEvent;
import com.tomatolive.modules.tracking.model.TrackingEventType;
import com.tomatolive.modules.tracking.pubsub.TrackingEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderTrackingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    private OrderRepository orderRepository;
    private AssignmentRepository assignmentRepository;
    private RiderLocationStore locationStore;
    private EtaService etaService;
    private OrderTrackingRegistry registry;
    private InMemoryTrackingEventPublisher publisher;
    private OrderTrackingService service;

    @BeforeEach
    void setUp() {
        TrackingProperties props = new TrackingProperties(
                60000L, 15000L, 50, Duration.ofMinutes(30),
                new TrackingProperties.EtaProperties("", 2000L, Duration.ofSeconds(60), 75.0, 0.10, 0.25));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        orderRepository = mock(OrderRepository.class);
        assignmentRepository = mock(AssignmentRepository.class);
        locationStore = mock(RiderLocationStore.class);
        etaService = mock(EtaService.class);
        registry = new OrderTrackingRegistry(props, clock);
        publisher = new InMemoryTrackingEventPublisher(registry, clock);
        service = new OrderTrackingService(
                orderRepository, assignmentRepository, locationStore, etaService, registry, publisher, clock);
    }

    @Test
    void preventsUnauthorizedSubscriptionToAnotherCustomersOrder() {
        UUID ownerUserId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        Order order = orderOwnedBy(ownerUserId, OrderStatus.OUT_FOR_DELIVERY);
        when(orderRepository.findTrackingViewById(order.getId())).thenReturn(Optional.of(order));

        AuthenticatedUser otherCustomer = new AuthenticatedUser(otherUserId, "b@test.local", "hash", UserRole.CUSTOMER, true);
        assertThatThrownBy(() -> service.subscribe(order.getId(), otherCustomer, null))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED);
                });

        assertThat(registry.subscriberCount(order.getId())).isZero();
    }

    @Test
    void supportsInitialSnapshotMultipleSubscribersReassignmentDisconnectAndOrderIsolation() {
        UUID ownerUserId = UUID.randomUUID();
        Order orderA = orderOwnedBy(ownerUserId, OrderStatus.OUT_FOR_DELIVERY);
        Order orderB = orderOwnedBy(UUID.randomUUID(), OrderStatus.PREPARING);
        UUID rider1Id = UUID.randomUUID();
        UUID rider2Id = UUID.randomUUID();

        RiderAssignment assignment = assignment(orderA, rider1Id);
        when(orderRepository.findTrackingViewById(orderA.getId())).thenReturn(Optional.of(orderA));
        when(orderRepository.findTrackingViewById(orderB.getId())).thenReturn(Optional.of(orderB));
        when(assignmentRepository.findActiveByOrderId(orderA.getId())).thenReturn(Optional.of(assignment));
        when(assignmentRepository.findActiveByOrderId(orderB.getId())).thenReturn(Optional.empty());
        when(locationStore.getSnapshot(rider1Id)).thenReturn(Optional.of(
                new RiderLocationStore.LiveRiderSnapshot(rider1Id, 30.2672, -97.7431, 5L, NOW, NOW, "ONLINE")));
        when(etaService.estimateEta(eq(orderA.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(EtaEstimate.unavailable("Routing provider data unavailable"));

        AuthenticatedUser ownerPrincipal = new AuthenticatedUser(ownerUserId, "a@test.local", "hash", UserRole.CUSTOMER, true);
        AuthenticatedUser orderBOwner = new AuthenticatedUser(orderB.getCustomer().getUser().getId(), "b@test.local", "hash", UserRole.CUSTOMER, true);

        SseEmitter sub1 = service.subscribe(orderA.getId(), ownerPrincipal, null);
        SseEmitter sub2 = service.subscribe(orderA.getId(), ownerPrincipal, null);
        SseEmitter subB = service.subscribe(orderB.getId(), orderBOwner, null);

        assertThat(registry.subscriberCount(orderA.getId())).isEqualTo(2);
        assertThat(registry.subscriberCount(orderB.getId())).isEqualTo(1);

        // Publish reassignment + location + delivered on orderA only
        TrackingEvent e1 = publisher.publish(orderA.getId(), TrackingEventType.RIDER_ASSIGNED,
                Map.of("orderId", orderA.getId().toString(), "riderId", rider2Id.toString(), "reassigned", true));
        TrackingEvent e2 = publisher.publish(orderA.getId(), TrackingEventType.RIDER_LOCATION_UPDATED,
                Map.of("orderId", orderA.getId().toString(), "riderId", rider2Id.toString(), "latitude", 30.27, "longitude", -97.74));
        service.publishStatusChange(orderA.getId(), OrderStatus.DELIVERED);

        // Order-scoped isolation: orderB never receives orderA events
        assertThat(publisher.getEventsAfter(orderA.getId(), e1.eventId()))
                .extracting(TrackingEvent::type)
                .containsExactly(TrackingEventType.RIDER_LOCATION_UPDATED, TrackingEventType.ORDER_DELIVERED);
        assertThat(publisher.getEventsAfter(orderB.getId(), e1.eventId())).isEmpty();

        // DELIVERED closed the 2 prior SSE sessions; reconnecting with Last-Event-ID registers 1 active emitter
        SseEmitter reconnected = service.subscribe(orderA.getId(), ownerPrincipal, e2.eventId());
        assertThat(reconnected).isNotNull();
        assertThat(registry.subscriberCount(orderA.getId())).isEqualTo(1);

        // Disconnect cleanup
        registry.remove(orderA.getId(), sub1);
        registry.remove(orderA.getId(), sub2);
        registry.remove(orderA.getId(), reconnected);
        registry.remove(orderB.getId(), subB);
        assertThat(registry.subscriberCount(orderA.getId())).isZero();
        assertThat(registry.subscriberCount(orderB.getId())).isZero();

        // Terminal status closes emitters and enforces per-order connection cap
        UUID capOrderId = UUID.randomUUID();
        for (int i = 0; i < 20; i++) {
            registry.register(capOrderId);
        }
        assertThatThrownBy(() -> registry.register(capOrderId))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        service.publishStatusChange(capOrderId, OrderStatus.CANCELLED);
        assertThat(registry.subscriberCount(capOrderId)).isZero();
    }

    private Order orderOwnedBy(UUID userId, OrderStatus status) {
        try {
            var userCtor = User.class.getDeclaredConstructor();
            userCtor.setAccessible(true);
            User user = userCtor.newInstance();
            ReflectionTestUtils.setField(user, "id", userId);

            var custCtor = Customer.class.getDeclaredConstructor();
            custCtor.setAccessible(true);
            Customer customer = custCtor.newInstance();
            ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(customer, "user", user);

            var orderCtor = Order.class.getDeclaredConstructor();
            orderCtor.setAccessible(true);
            Order order = orderCtor.newInstance();
            ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(order, "customer", customer);
            ReflectionTestUtils.setField(order, "status", status);
            ReflectionTestUtils.setField(order, "deliveryLatitude", 30.2972);
            ReflectionTestUtils.setField(order, "deliveryLongitude", -97.7431);
            return order;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private RiderAssignment assignment(Order order, UUID riderId) {
        try {
            var riderCtor = Rider.class.getDeclaredConstructor();
            riderCtor.setAccessible(true);
            Rider rider = riderCtor.newInstance();
            ReflectionTestUtils.setField(rider, "id", riderId);

            RiderAssignment assignment = RiderAssignment.assigned(order, rider, null, NOW);
            ReflectionTestUtils.setField(assignment, "id", UUID.randomUUID());
            return assignment;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class InMemoryTrackingEventPublisher implements TrackingEventPublisher {
        private final ConcurrentHashMap<UUID, List<TrackingEvent>> logByOrder = new ConcurrentHashMap<>();
        private final OrderTrackingRegistry registry;
        private final Clock clock;
        private long seq = 0;

        InMemoryTrackingEventPublisher(OrderTrackingRegistry registry, Clock clock) {
            this.registry = registry;
            this.clock = clock;
        }

        @Override
        public synchronized TrackingEvent publish(UUID orderId, TrackingEventType type, Map<String, Object> data) {
            Instant now = clock.instant();
            TrackingEvent event = new TrackingEvent(now.toEpochMilli() + "-" + (++seq), orderId, type, now, data);
            logByOrder.computeIfAbsent(orderId, k -> new ArrayList<>()).add(event);
            registry.broadcastToOrder(event);
            return event;
        }

        @Override
        public synchronized List<TrackingEvent> getEventsAfter(UUID orderId, String lastEventId) {
            List<TrackingEvent> list = logByOrder.getOrDefault(orderId, List.of());
            List<TrackingEvent> missed = new ArrayList<>();
            boolean found = false;
            for (TrackingEvent e : list) {
                if (found) {
                    missed.add(e);
                } else if (lastEventId.equals(e.eventId())) {
                    found = true;
                }
            }
            return found ? missed : List.of();
        }
    }
}
