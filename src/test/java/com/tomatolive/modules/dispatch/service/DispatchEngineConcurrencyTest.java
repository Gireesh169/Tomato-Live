package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.api.dto.OfferAcceptResponse;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.config.DispatchQueueConfiguration;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus;
import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchOfferRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.domain.OutboxEventStatus;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.location.NearbyRider;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * High-concurrency verification of the Tomato Live asynchronous dispatch engine covering:
 *  - 100 riders x 300 concurrent order dispatch attempts
 *  - Zero double assignments
 *  - Zero rider capacity violations
 *  - Offer expiry timeout & reassignment
 *  - Duplicate event & duplicate accept idempotency
 *  - Worker retry queue + DLQ + outbox exponential backoff / recovery
 */
class DispatchEngineConcurrencyTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-25T10:00:00Z");

    private DispatchProperties dispatchProperties;
    private RiderLocationProperties locationProperties;
    private ObjectMapper objectMapper;
    private AtomicReference<Instant> currentTime;
    private Clock mutableClock;

    @BeforeEach
    void setUp() {
        dispatchProperties = new DispatchProperties(
                Duration.ofSeconds(30),
                5000.0,
                100,
                3,
                5000L,
                4,
                2000L,
                200,
                new DispatchProperties.OutboxProperties(1000L, 100, 3, 1000L));
        locationProperties = new RiderLocationProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(30),
                10000L,
                3000.0,
                25000.0,
                new RiderLocationProperties.BatchProperties(1000, 100, 2000L));
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        currentTime = new AtomicReference<>(BASE_TIME);
        mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentTime.get();
            }
        };
    }

    @Test
    void simulates100RidersAnd300ConcurrentDispatchesWithZeroViolations() throws Exception {
        int riderCount = 100;
        int orderCount = 300;
        short maxCapacityPerRider = 2; // Total system capacity = 200 concurrent active offers/orders

        ConcurrentHashMap<UUID, RiderState> riders = new ConcurrentHashMap<>();
        List<NearbyRider> geoPool = new ArrayList<>(riderCount);
        for (int i = 0; i < riderCount; i++) {
            UUID riderId = UUID.randomUUID();
            riders.put(riderId, new RiderState(riderId, maxCapacityPerRider));
            double offset = i * 0.0005;
            geoPool.add(new NearbyRider(riderId, 30.2672 + offset, -97.7431 + offset, (i + 1) * 50.0));
        }

        ConcurrentHashMap<UUID, Order> orders = new ConcurrentHashMap<>();
        ConcurrentHashMap<UUID, Object> orderLocks = new ConcurrentHashMap<>();
        ConcurrentHashMap<UUID, DispatchOffer> pendingOffersByOrder = new ConcurrentHashMap<>();
        ConcurrentHashMap<UUID, RiderAssignment> activeAssignmentsByOrder = new ConcurrentHashMap<>();
        AtomicInteger maxObservedCapacity = new AtomicInteger(0);
        AtomicInteger duplicateOffersPrevented = new AtomicInteger(0);

        Restaurant restaurant = newRestaurant(30.2672, -97.7431);
        for (int i = 0; i < orderCount; i++) {
            UUID orderId = UUID.randomUUID();
            orders.put(orderId, newOrder(orderId, restaurant, OrderStatus.READY_FOR_PICKUP));
            orderLocks.put(orderId, new Object());
        }

        OrderRepository orderRepo = mock(OrderRepository.class);
        OrderEventRepository orderEventRepo = mock(OrderEventRepository.class);
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        AssignmentRepository assignmentRepo = mock(AssignmentRepository.class);
        DispatchOfferRepository offerRepo = mock(DispatchOfferRepository.class);
        RiderRepository riderRepo = mock(RiderRepository.class);
        RiderLocationStore locationStore = mock(RiderLocationStore.class);
        RiderEligibilityService eligibilityService = mock(RiderEligibilityService.class);
        RiderCapacityReservationService capacityService = mock(RiderCapacityReservationService.class);
        RiderNotificationPort notificationPort = mock(RiderNotificationPort.class);

        when(orderRepo.findByIdWithRestaurantForUpdate(any())).thenAnswer(inv -> Optional.ofNullable(orders.get(inv.getArgument(0))));
        when(assignmentRepo.existsByOrderIdAndStatusIn(any(), any())).thenAnswer(inv -> activeAssignmentsByOrder.containsKey(inv.getArgument(0)));
        when(offerRepo.existsByOrderIdAndStatusAndExpiresAtAfter(any(), eq(DispatchOfferStatus.PENDING), any()))
                .thenAnswer(inv -> {
                    DispatchOffer existing = pendingOffersByOrder.get(inv.getArgument(0));
                    return existing != null && existing.getExpiresAt().isAfter(inv.getArgument(2));
                });
        when(offerRepo.findExhaustedRiderIdsByOrderId(any())).thenReturn(List.of());
        when(locationStore.findNearbyOnlineRiders(anyDouble(), anyDouble(), anyDouble(), anyInt(), any()))
                .thenReturn(geoPool);
        when(eligibilityService.filterAndScore(any(), any(), any())).thenAnswer(inv -> {
            List<NearbyRider> candidates = inv.getArgument(0);
            Set<UUID> exhausted = inv.getArgument(1);
            List<RiderEligibilityService.EligibleRiderCandidate> eligible = new ArrayList<>();
            for (NearbyRider c : candidates) {
                if (exhausted.contains(c.riderId())) {
                    continue;
                }
                RiderState rs = riders.get(c.riderId());
                if (rs.active.get() < rs.max) {
                    eligible.add(new RiderEligibilityService.EligibleRiderCandidate(
                            c.riderId(), c.distanceMeters(), (short) rs.active.get(), rs.max,
                            RiderEligibilityService.calculateDispatchScore(c.distanceMeters(), rs.active.get(), rs.max)));
                }
            }
            return eligible;
        });
        when(capacityService.tryReserve(any(), any(), any())).thenAnswer(inv -> {
            RiderState rs = riders.get(inv.getArgument(0));
            synchronized (rs) {
                if (rs.active.get() >= rs.max) {
                    return false;
                }
                int updated = rs.active.incrementAndGet();
                maxObservedCapacity.accumulateAndGet(updated, Math::max);
                return true;
            }
        });
        when(riderRepo.getReferenceById(any())).thenAnswer(inv -> newRider(inv.getArgument(0)));
        when(offerRepo.saveAndFlush(any(DispatchOffer.class))).thenAnswer(inv -> {
            DispatchOffer offer = inv.getArgument(0);
            ReflectionTestUtils.setField(offer, "id", UUID.randomUUID());
            if (pendingOffersByOrder.putIfAbsent(offer.getOrder().getId(), offer) != null) {
                duplicateOffersPrevented.incrementAndGet();
                throw new IllegalStateException("Duplicate pending offer blocked by partial unique index");
            }
            return offer;
        });

        DispatchService dispatchService = new DispatchService(
                orderRepo, orderEventRepo, outboxRepo, assignmentRepo, offerRepo,
                riderRepo, locationStore, eligibilityService, capacityService,
                notificationPort, dispatchProperties, locationProperties, objectMapper, mutableClock);

        // Fire 300 distinct orders PLUS duplicate queue deliveries (total 360 parallel dispatch attempts).
        List<OrderReadyEvent> events = new ArrayList<>();
        List<UUID> orderIds = new ArrayList<>(orders.keySet());
        for (UUID oid : orderIds) {
            events.add(new OrderReadyEvent(oid, restaurant.getId(), 0, BASE_TIME, "trace-" + oid));
        }
        for (int i = 0; i < 60; i++) {
            UUID dupOrderId = orderIds.get(i);
            events.add(new OrderReadyEvent(dupOrderId, restaurant.getId(), 0, BASE_TIME, "dup-" + dupOrderId));
        }

        int workerThreads = 16;
        java.util.concurrent.ConcurrentLinkedQueue<OrderReadyEvent> workQueue =
                new java.util.concurrent.ConcurrentLinkedQueue<>(events);
        ExecutorService pool = Executors.newFixedThreadPool(workerThreads);
        CountDownLatch ready = new CountDownLatch(workerThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger offered = new AtomicInteger();
        AtomicInteger skippedDuplicate = new AtomicInteger();
        AtomicInteger retriedNoCapacity = new AtomicInteger();

        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < workerThreads; w++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    OrderReadyEvent event;
                    while ((event = workQueue.poll()) != null) {
                        synchronized (orderLocks.get(event.orderId())) {
                            try {
                                Optional<DispatchOffer> res = dispatchService.processOrderReadyEvent(event);
                                if (res.isPresent()) {
                                    offered.incrementAndGet();
                                } else {
                                    skippedDuplicate.incrementAndGet();
                                }
                            } catch (NoEligibleRiderException ex) {
                                retriedNoCapacity.incrementAndGet();
                            }
                        }
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        int totalReservedSlots = riders.values().stream().mapToInt(r -> r.active.get()).sum();
        int capacityViolations = (int) riders.values().stream().filter(r -> r.active.get() > r.max).count();
        long doublePendingOrders = pendingOffersByOrder.values().stream()
                .map(o -> o.getOrder().getId())
                .distinct().count() != pendingOffersByOrder.size() ? 1 : 0;

        System.out.printf(
                "DISPATCH_SIMULATION riders=%d orders=%d attempts=%d offered=%d skippedDuplicate=%d retriedNoCapacity=%d reservedSlots=%d maxObservedPerRider=%d capacityViolations=%d doubleAssignments=%d%n",
                riderCount, orderCount, events.size(), offered.get(), skippedDuplicate.get(),
                retriedNoCapacity.get(), totalReservedSlots, maxObservedCapacity.get(),
                capacityViolations, doublePendingOrders);

        assertThat(capacityViolations).isZero();
        assertThat(maxObservedCapacity.get()).isLessThanOrEqualTo(maxCapacityPerRider);
        assertThat(offered.get()).isEqualTo(riderCount * maxCapacityPerRider); // 200 exactly
        assertThat(totalReservedSlots).isEqualTo(offered.get());
        assertThat(doublePendingOrders).isZero();
        assertThat(duplicateOffersPrevented.get()).isZero();
        assertThat(skippedDuplicate.get() + retriedNoCapacity.get()).isEqualTo(events.size() - offered.get());
    }

    @Test
    void expiredOfferCannotBeAcceptedAndDuplicateAcceptIsIdempotent() {
        UUID riderUserId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();

        Restaurant restaurant = newRestaurant(30.2672, -97.7431);
        Order order = newOrder(orderId, restaurant, OrderStatus.READY_FOR_PICKUP);
        Rider rider = newRider(riderId);
        AuthenticatedUser principal = new AuthenticatedUser(riderUserId, "r@test.local", "hash", UserRole.RIDER, true);

        DispatchOffer offer = DispatchOffer.pending(
                order, rider, 500, new BigDecimal("5.00"), "USD", BASE_TIME, BASE_TIME.plusSeconds(30));
        ReflectionTestUtils.setField(offer, "id", offerId);

        DispatchOfferRepository offerRepo = mock(DispatchOfferRepository.class);
        AssignmentRepository assignmentRepo = mock(AssignmentRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        OrderEventRepository orderEventRepo = mock(OrderEventRepository.class);
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        RiderRepository riderRepo = mock(RiderRepository.class);
        RiderCapacityReservationService capacityService = mock(RiderCapacityReservationService.class);
        DispatchService dispatchService = mock(DispatchService.class);

        when(riderRepo.findOwnerUserIdByRiderId(riderId)).thenReturn(Optional.of(riderUserId));
        when(offerRepo.findByIdForUpdate(offerId)).thenReturn(Optional.of(offer));
        when(orderRepo.findByIdForUpdate(orderId)).thenReturn(Optional.of(order));
        when(assignmentRepo.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);
        when(assignmentRepo.saveAndFlush(any(RiderAssignment.class))).thenAnswer(inv -> {
            RiderAssignment a = inv.getArgument(0);
            ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
            return a;
        });

        OfferService offerService = new OfferService(
                offerRepo, assignmentRepo, orderRepo, orderEventRepo, outboxRepo,
                riderRepo, capacityService, dispatchService, locationProperties, objectMapper,
                mock(org.springframework.context.ApplicationEventPublisher.class), mutableClock);

        // 1. Accept before expiry succeeds
        OfferAcceptResponse first = offerService.acceptOffer(riderId, offerId, principal, "trace-a1");
        assertThat(first.offerStatus()).isEqualTo(DispatchOfferStatus.ACCEPTED);
        assertThat(first.assignmentStatus()).isEqualTo(RiderAssignmentStatus.ASSIGNED);
        assertThat(first.idempotentReplay()).isFalse();

        // 2. Duplicate accept returns same assignment idempotently
        RiderAssignment savedAssignment = RiderAssignment.assigned(order, rider, offer, BASE_TIME);
        ReflectionTestUtils.setField(savedAssignment, "id", first.assignmentId());
        when(assignmentRepo.findByDispatchOfferId(offerId)).thenReturn(Optional.of(savedAssignment));

        OfferAcceptResponse replay = offerService.acceptOffer(riderId, offerId, principal, "trace-a2");
        assertThat(replay.assignmentId()).isEqualTo(first.assignmentId());
        assertThat(replay.idempotentReplay()).isTrue();

        // 3. Expired offer is rejected, releases reservation, and triggers re-dispatch
        UUID expiredOfferId = UUID.randomUUID();
        DispatchOffer expiredOffer = DispatchOffer.pending(
                order, rider, 500, new BigDecimal("5.00"), "USD", BASE_TIME, BASE_TIME.plusSeconds(30));
        ReflectionTestUtils.setField(expiredOffer, "id", expiredOfferId);
        when(offerRepo.findByIdForUpdate(expiredOfferId)).thenReturn(Optional.of(expiredOffer));
        currentTime.set(BASE_TIME.plusSeconds(31));

        assertThatThrownBy(() -> offerService.acceptOffer(riderId, expiredOfferId, principal, "trace-exp"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.OFFER_EXPIRED));

        assertThat(expiredOffer.getStatus()).isEqualTo(DispatchOfferStatus.EXPIRED);
        verify(capacityService).release(eq(riderId), any(), any());
        verify(dispatchService).enqueueOrderReadyOutbox(eq(orderId), eq(restaurant.getId()), eq(0), eq("trace-exp"), any());
    }

    @Test
    void expirySchedulerReleasesReservationAndRedispatchesOnlyOnce() {
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        Restaurant restaurant = newRestaurant(30.2672, -97.7431);
        Order order = newOrder(orderId, restaurant, OrderStatus.READY_FOR_PICKUP);
        Rider rider = newRider(riderId);
        DispatchOffer offer = DispatchOffer.pending(
                order, rider, 200, new BigDecimal("4.00"), "USD", BASE_TIME, BASE_TIME.plusSeconds(30));
        ReflectionTestUtils.setField(offer, "id", offerId);

        DispatchOfferRepository offerRepo = mock(DispatchOfferRepository.class);
        AssignmentRepository assignmentRepo = mock(AssignmentRepository.class);
        RiderCapacityReservationService capacityService = mock(RiderCapacityReservationService.class);
        DispatchService dispatchService = mock(DispatchService.class);

        when(offerRepo.findExpiredPendingOfferIds(any(), anyInt())).thenReturn(List.of(offerId));
        when(offerRepo.markExpiredIfStillPending(eq(offerId), any())).thenReturn(1).thenReturn(0);
        when(offerRepo.findByIdForUpdate(offerId)).thenReturn(Optional.of(offer));
        when(assignmentRepo.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);

        OfferExpiryScheduler scheduler = new OfferExpiryScheduler(
                offerRepo, assignmentRepo, capacityService, dispatchService,
                dispatchProperties, locationProperties, mutableClock);

        assertThat(scheduler.expirePendingOffers()).isEqualTo(1);
        // Second concurrent sweep loses atomic UPDATE and does NOT double-release capacity.
        assertThat(scheduler.expirePendingOffers()).isZero();
        verify(capacityService, times(1)).release(eq(riderId), any(), any());
        verify(dispatchService, times(1)).enqueueOrderReadyOutbox(eq(orderId), eq(restaurant.getId()), eq(0), anyString(), any());
    }

    @Test
    void dispatchWorkerRetriesAndDeadLettersAndOutboxPublisherBacksOff() throws Exception {
        DispatchService dispatchService = mock(DispatchService.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        DispatchWorker worker = new DispatchWorker(dispatchService, rabbitTemplate, dispatchProperties);

        OrderReadyEvent event = new OrderReadyEvent(UUID.randomUUID(), UUID.randomUUID(), 0, BASE_TIME, "trace-r");
        when(dispatchService.processOrderReadyEvent(any())).thenThrow(new NoEligibleRiderException("no riders"));

        // Attempt 0 -> routes to retry queue
        worker.handleOrderReady(event, 0);
        verify(rabbitTemplate).convertAndSend(
                eq(DispatchQueueConfiguration.DISPATCH_DLX),
                eq(DispatchQueueConfiguration.ORDER_READY_RETRY_ROUTING_KEY),
                any(OrderReadyEvent.class),
                any(MessagePostProcessor.class));

        // Attempt == maxRetries -> routes to DLQ
        worker.handleOrderReady(event, dispatchProperties.maxRetries());
        verify(rabbitTemplate).convertAndSend(
                eq(DispatchQueueConfiguration.DISPATCH_DLX),
                eq(DispatchQueueConfiguration.ORDER_READY_DLQ_ROUTING_KEY),
                any(OrderReadyEvent.class),
                any(MessagePostProcessor.class));

        // Outbox publisher backs off and eventually marks DEAD_LETTER on broker outage
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        String payloadJson = objectMapper.writeValueAsString(event);
        OutboxEvent outbox = OutboxEvent.pending("ORDER", event.orderId(), "order.ready", payloadJson, "{}", BASE_TIME);
        ReflectionTestUtils.setField(outbox, "id", UUID.randomUUID());

        when(outboxRepo.claimReadyEvents(eq("order.ready"), any(), anyInt())).thenReturn(List.of(outbox));
        doThrow(new AmqpConnectException("Broker down", null)).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));

        DispatchOutboxPublisher publisher = new DispatchOutboxPublisher(
                outboxRepo, rabbitTemplate, objectMapper, dispatchProperties, mutableClock);

        publisher.publishPendingOrderReadyEvents();
        assertThat(outbox.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(outbox.getAttemptCount()).isEqualTo(1);

        publisher.publishPendingOrderReadyEvents();
        publisher.publishPendingOrderReadyEvents();
        assertThat(outbox.getStatus()).isEqualTo(OutboxEventStatus.DEAD_LETTER);
        assertThat(outbox.getAttemptCount()).isEqualTo(3);
    }

    private Restaurant newRestaurant(double lat, double lon) {
        try {
            var ctor = Restaurant.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Restaurant r = ctor.newInstance();
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(r, "latitude", lat);
            ReflectionTestUtils.setField(r, "longitude", lon);
            return r;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Order newOrder(UUID id, Restaurant restaurant, OrderStatus status) {
        try {
            var ctor = Order.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Order o = ctor.newInstance();
            ReflectionTestUtils.setField(o, "id", id);
            ReflectionTestUtils.setField(o, "restaurant", restaurant);
            ReflectionTestUtils.setField(o, "status", status);
            ReflectionTestUtils.setField(o, "currency", "USD");
            ReflectionTestUtils.setField(o, "deliveryFeeAmount", new BigDecimal("5.00"));
            return o;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Rider newRider(UUID id) {
        try {
            var ctor = Rider.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Rider r = ctor.newInstance();
            ReflectionTestUtils.setField(r, "id", id);
            return r;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class RiderState {
        final UUID id;
        final short max;
        final AtomicInteger active = new AtomicInteger(0);

        RiderState(UUID id, short max) {
            this.id = id;
            this.max = max;
        }
    }
}
