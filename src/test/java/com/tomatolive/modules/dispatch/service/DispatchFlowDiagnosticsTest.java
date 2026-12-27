package com.tomatolive.modules.dispatch.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.modules.dispatch.config.DispatchProperties;
import com.tomatolive.modules.dispatch.config.DispatchQueueConfiguration;
import com.tomatolive.modules.dispatch.domain.DispatchOffer;
import com.tomatolive.modules.dispatch.domain.DispatchOfferStatus;
import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.repository.DispatchOfferRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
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
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DispatchFlowDiagnosticsTest {

    private static final Instant NOW = Instant.parse("2026-12-27T07:30:00Z");

    private DispatchProperties dispatchProperties;
    private RiderLocationProperties locationProperties;
    private ObjectMapper objectMapper;
    private Clock clock;

    private OrderRepository orderRepository;
    private OrderEventRepository orderEventRepository;
    private OutboxEventRepository outboxEventRepository;
    private AssignmentRepository assignmentRepository;
    private DispatchOfferRepository offerRepository;
    private RiderRepository riderRepository;
    private RiderLocationStore locationStore;
    private RiderEligibilityService eligibilityService;
    private RiderCapacityReservationService capacityReservationService;
    private RiderNotificationPort notificationPort;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        dispatchProperties = new DispatchProperties(
                Duration.ofSeconds(30),
                5000.0,
                20,
                5,
                5000L,
                4,
                2000L,
                200,
                new DispatchProperties.OutboxProperties(1000L, 100, 8, 1000L));
        locationProperties = new RiderLocationProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(30),
                10000L,
                3000.0,
                25000.0,
                new RiderLocationProperties.BatchProperties(1000, 100, 2000L));
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        clock = Clock.fixed(NOW, ZoneOffset.UTC);

        orderRepository = mock(OrderRepository.class);
        orderEventRepository = mock(OrderEventRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        assignmentRepository = mock(AssignmentRepository.class);
        offerRepository = mock(DispatchOfferRepository.class);
        riderRepository = mock(RiderRepository.class);
        locationStore = mock(RiderLocationStore.class);
        eligibilityService = mock(RiderEligibilityService.class);
        capacityReservationService = mock(RiderCapacityReservationService.class);
        notificationPort = mock(RiderNotificationPort.class);

        dispatchService = new DispatchService(
                orderRepository,
                orderEventRepository,
                outboxEventRepository,
                assignmentRepository,
                offerRepository,
                riderRepository,
                locationStore,
                eligibilityService,
                capacityReservationService,
                notificationPort,
                dispatchProperties,
                locationProperties,
                objectMapper,
                clock);
    }

    @Test
    void markOrderReadyCreatesOrderEventAndOutboxEvent() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = mockOrder(orderId, restaurantId, OrderStatus.PREPARING, 16.526, 80.588);
        when(orderRepository.findByIdWithRestaurantForUpdate(orderId)).thenReturn(Optional.of(order));

        dispatchService.markOrderReadyAndEnqueue(orderId, "trace-ready-1");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.READY_FOR_PICKUP);
        ArgumentCaptor<OrderEvent> orderEventCaptor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(orderEventCaptor.capture());
        assertThat(orderEventCaptor.getValue().getEventType()).isEqualTo("ORDER_READY");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(outboxCaptor.capture());
        OutboxEvent saved = outboxCaptor.getValue();
        assertThat(saved.getEventType()).isEqualTo(DispatchOutboxPublisher.EVENT_ORDER_READY);
        assertThat(saved.getStatus()).isEqualTo(OutboxEventStatus.PENDING);

        OrderReadyEvent payload = objectMapper.readValue(saved.getPayload(), OrderReadyEvent.class);
        assertThat(payload.orderId()).isEqualTo(orderId);
        assertThat(payload.restaurantId()).isEqualTo(restaurantId);
        assertThat(payload.traceId()).isEqualTo("trace-ready-1");
    }

    @Test
    void outboxPublisherClaimsAndPublishesOrderReadyToRabbitMq() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        OrderReadyEvent event = new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-pub-1");
        OutboxEvent outbox = OutboxEvent.pending(
                "ORDER",
                orderId,
                DispatchOutboxPublisher.EVENT_ORDER_READY,
                objectMapper.writeValueAsString(event),
                "{\"traceId\":\"trace-pub-1\"}",
                NOW);
        ReflectionTestUtils.setField(outbox, "id", UUID.randomUUID());

        when(outboxEventRepository.claimReadyEvents(
                eq(DispatchOutboxPublisher.EVENT_ORDER_READY), eq(NOW), eq(100)))
                .thenReturn(List.of(outbox));

        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        DispatchOutboxPublisher publisher = new DispatchOutboxPublisher(
                outboxEventRepository, rabbitTemplate, objectMapper, dispatchProperties, clock);

        int published = publisher.publishPendingOrderReadyEvents();

        assertThat(published).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        verify(rabbitTemplate).convertAndSend(
                eq(DispatchQueueConfiguration.DISPATCH_EXCHANGE),
                eq(DispatchQueueConfiguration.ORDER_READY_ROUTING_KEY),
                eq(event),
                any(MessagePostProcessor.class));
    }

    @Test
    void workerConsumesOrderReadyAndProcessesDispatch() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        DispatchService mockedDispatch = mock(DispatchService.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        DispatchWorker worker = new DispatchWorker(mockedDispatch, rabbitTemplate, dispatchProperties);

        OrderReadyEvent event = new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-consume-1");
        worker.handleOrderReady(event, 0);

        verify(mockedDispatch).processOrderReadyEvent(event);
        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class));
    }

    @Test
    void fullDispatchFindsNearbyRiderReservesCapacityCreatesOfferAndNotifies() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Order order = mockOrder(orderId, restaurantId, OrderStatus.READY_FOR_PICKUP, 16.526, 80.588);
        Rider rider = mock(Rider.class);
        when(rider.getId()).thenReturn(riderId);

        when(orderRepository.findByIdWithRestaurantForUpdate(orderId)).thenReturn(Optional.of(order));
        when(assignmentRepository.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);
        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(orderId), eq(DispatchOfferStatus.PENDING), eq(NOW))).thenReturn(false);
        when(locationStore.findNearbyOnlineRiders(16.526, 80.588, 5000.0, 20, NOW.minusSeconds(60)))
                .thenReturn(List.of(new NearbyRider(riderId, 16.5344, 80.6158, 3110.0)));
        when(offerRepository.findExhaustedRiderIdsByOrderId(orderId)).thenReturn(List.of());
        when(eligibilityService.filterAndScore(any(), any(), eq(NOW.minusSeconds(60))))
                .thenReturn(List.of(new RiderEligibilityService.EligibleRiderCandidate(
                        riderId, 3110.0, (short) 0, (short) 1, 3.11)));
        when(capacityReservationService.tryReserve(riderId, NOW, NOW.minusSeconds(60))).thenReturn(true);
        when(riderRepository.getReferenceById(riderId)).thenReturn(rider);
        when(offerRepository.saveAndFlush(any(DispatchOffer.class))).thenAnswer(inv -> {
            DispatchOffer offer = inv.getArgument(0);
            ReflectionTestUtils.setField(offer, "id", UUID.randomUUID());
            return offer;
        });

        Optional<DispatchOffer> result = dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-ok-1"));

        assertThat(result).isPresent();
        DispatchOffer offer = result.get();
        assertThat(offer.getStatus()).isEqualTo(DispatchOfferStatus.PENDING);
        assertThat(offer.getDistanceMeters()).isEqualTo(3110);
        assertThat(offer.getExpiresAt()).isEqualTo(NOW.plusSeconds(30));

        verify(capacityReservationService).tryReserve(riderId, NOW, NOW.minusSeconds(60));
        verify(notificationPort).notifyOfferCreated(
                eq(riderId), eq(orderId), eq(offer.getId()), eq(3110),
                any(), eq("INR"), eq(NOW.plusSeconds(30)), eq("trace-ok-1"));
    }

    @Test
    void duplicateOrderReadyIsIdempotentWhenAssignedOrPendingOfferExists() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = mockOrder(orderId, restaurantId, OrderStatus.READY_FOR_PICKUP, 16.526, 80.588);
        when(orderRepository.findByIdWithRestaurantForUpdate(orderId)).thenReturn(Optional.of(order));

        when(assignmentRepository.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(true);
        assertThat(dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 1, NOW, "trace-dup-1"))).isEmpty();

        when(assignmentRepository.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);
        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(orderId), eq(DispatchOfferStatus.PENDING), eq(NOW))).thenReturn(true);
        assertThat(dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 1, NOW, "trace-dup-2"))).isEmpty();

        verify(locationStore, never()).findNearbyOnlineRiders(anyDouble(), anyDouble(), anyDouble(), anyInt(), any());
        verify(capacityReservationService, never()).tryReserve(any(), any(), any());
    }

    @Test
    void noEligibleRiderReportsExactFailureReason() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Order order = mockOrder(orderId, restaurantId, OrderStatus.READY_FOR_PICKUP, 16.526, 80.588);

        when(orderRepository.findByIdWithRestaurantForUpdate(orderId)).thenReturn(Optional.of(order));
        when(assignmentRepository.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);
        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(orderId), eq(DispatchOfferStatus.PENDING), eq(NOW))).thenReturn(false);

        when(locationStore.findNearbyOnlineRiders(anyDouble(), anyDouble(), anyDouble(), anyInt(), any()))
                .thenReturn(List.of());
        assertThatThrownBy(() -> dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-none-1")))
                .isInstanceOf(NoEligibleRiderException.class)
                .hasMessageContaining("NO_REDIS_GEO_CANDIDATES");

        when(locationStore.findNearbyOnlineRiders(anyDouble(), anyDouble(), anyDouble(), anyInt(), any()))
                .thenReturn(List.of(new NearbyRider(riderId, 16.53, 80.61, 2000.0)));
        when(offerRepository.findExhaustedRiderIdsByOrderId(orderId)).thenReturn(List.of(riderId));
        when(eligibilityService.filterAndScore(any(), eq(Set.of(riderId)), any())).thenReturn(List.of());
        assertThatThrownBy(() -> dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-none-2")))
                .isInstanceOf(NoEligibleRiderException.class)
                .hasMessageContaining("ALL_CANDIDATES_EXHAUSTED");

        when(offerRepository.findExhaustedRiderIdsByOrderId(orderId)).thenReturn(List.of());
        when(eligibilityService.filterAndScore(any(), eq(Set.of()), any())).thenReturn(List.of());
        assertThatThrownBy(() -> dispatchService.processOrderReadyEvent(
                new OrderReadyEvent(orderId, restaurantId, 0, NOW, "trace-none-3")))
                .isInstanceOf(NoEligibleRiderException.class)
                .hasMessageContaining("NO_POSTGRES_ELIGIBLE_RIDERS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void eligibilityServiceFiltersExhaustedAndEnforcesPostgresPredicates() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        RiderEligibilityService realEligibility = new RiderEligibilityService(jdbcTemplate);

        UUID eligibleId = UUID.randomUUID();
        UUID exhaustedId = UUID.randomUUID();
        Instant minHeartbeat = NOW.minusSeconds(60);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> argsCaptor = ArgumentCaptor.forClass(Object[].class);
        when(jdbcTemplate.query(sqlCaptor.capture(), any(RowMapper.class), argsCaptor.capture()))
                .thenReturn(new ArrayList<>(List.of(new RiderEligibilityService.EligibleRiderCandidate(
                        eligibleId, 1200.0, (short) 0, (short) 1, 1.2))));

        List<RiderEligibilityService.EligibleRiderCandidate> result = realEligibility.filterAndScore(
                List.of(
                        new NearbyRider(exhaustedId, 16.526, 80.588, 300.0),
                        new NearbyRider(eligibleId, 16.530, 80.595, 1200.0)),
                Set.of(exhaustedId),
                minHeartbeat);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().riderId()).isEqualTo(eligibleId);
        assertThat(sqlCaptor.getValue())
                .contains("r.onboarding_status = 'ACTIVE'")
                .contains("ra.status = 'ONLINE'")
                .contains("ra.last_heartbeat_at >= ?")
                .contains("ra.active_order_count < r.max_concurrent_orders");
        assertThat(argsCaptor.getValue()).containsExactly(eligibleId, Timestamp.from(minHeartbeat));
    }

    @Test
    void retryDispatchReEnqueuesOnlyEligibleReadyOrder() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order readyOrder = mockOrder(orderId, restaurantId, OrderStatus.READY_FOR_PICKUP, 16.526, 80.588);
        when(orderRepository.findByIdWithRestaurantForUpdate(orderId)).thenReturn(Optional.of(readyOrder));
        when(assignmentRepository.existsByOrderIdAndStatusIn(eq(orderId), any())).thenReturn(false);
        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(orderId), eq(DispatchOfferStatus.PENDING), eq(NOW))).thenReturn(false);

        assertThat(dispatchService.retryDispatchIfEligible(orderId, "trace-retry-1")).isTrue();
        verify(outboxEventRepository).save(any(OutboxEvent.class));

        when(offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                eq(orderId), eq(DispatchOfferStatus.PENDING), eq(NOW))).thenReturn(true);
        assertThat(dispatchService.retryDispatchIfEligible(orderId, "trace-retry-2")).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void readyOrderRecoverySchedulerReEnqueuesStuckOrderWhenEligibleRiderExists() {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        DispatchService mockedDispatch = mock(DispatchService.class);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(jdbcTemplate.query(
                sqlCaptor.capture(),
                any(RowMapper.class),
                any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    RowMapper<Object> mapper = inv.getArgument(1);
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(orderId);
                    when(rs.getObject("restaurant_id", UUID.class)).thenReturn(restaurantId);
                    return List.of(mapper.mapRow(rs, 0));
                });

        ReadyOrderRecoveryScheduler scheduler = new ReadyOrderRecoveryScheduler(
                jdbcTemplate, mockedDispatch, locationProperties, clock, 30000L, 20);

        int recovered = scheduler.recoverUnassignedReadyOrders();

        assertThat(recovered).isEqualTo(1);
        assertThat(sqlCaptor.getValue())
                .contains("o.status = 'READY_FOR_PICKUP'")
                .contains("FOR UPDATE OF o SKIP LOCKED")
                .contains("dof.status IN ('REJECTED', 'EXPIRED')")
                .contains("av.status = 'ONLINE'");
        verify(mockedDispatch).enqueueOrderReadyOutbox(
                orderId, restaurantId, 0, "recovery-" + orderId, NOW);
    }

    private Order mockOrder(UUID orderId, UUID restaurantId, OrderStatus status, double lat, double lon) {
        Restaurant restaurant = mock(Restaurant.class);
        when(restaurant.getId()).thenReturn(restaurantId);
        when(restaurant.getLatitude()).thenReturn(lat);
        when(restaurant.getLongitude()).thenReturn(lon);

        Order order = mock(Order.class);
        when(order.getId()).thenReturn(orderId);
        when(order.getRestaurant()).thenReturn(restaurant);
        when(order.getDeliveryFeeAmount()).thenReturn(new BigDecimal("40.00"));
        when(order.getCurrency()).thenReturn("INR");

        final OrderStatus[] current = {status};
        when(order.getStatus()).thenAnswer(inv -> current[0]);
        when(order.markReadyForPickup(any())).thenAnswer(inv -> {
            if (current[0] == OrderStatus.READY_FOR_PICKUP) {
                return false;
            }
            current[0] = OrderStatus.READY_FOR_PICKUP;
            return true;
        });
        return order;
    }
}
