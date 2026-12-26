package com.tomatolive.modules.support.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import com.tomatolive.modules.support.api.dto.SupportAskRequest;
import com.tomatolive.modules.support.api.dto.SupportAskResponse;
import com.tomatolive.modules.support.client.AiSupportClient;
import com.tomatolive.modules.support.config.SupportProperties;
import com.tomatolive.modules.support.domain.SupportInteraction;
import com.tomatolive.modules.support.model.DelayCause;
import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.SupportIntent;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.support.repository.SupportInteractionRepository;
import com.tomatolive.modules.tracking.eta.EtaService;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SupportModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-25T13:00:00Z");

    private SupportProperties props;
    private Clock clock;
    private OrderRepository orderRepository;
    private OrderEventRepository orderEventRepository;
    private AssignmentRepository assignmentRepository;
    private RiderLocationStore locationStore;
    private EtaService etaService;
    private AiSupportClient aiClient;
    private SupportInteractionRepository interactionRepository;
    private UserRepository userRepository;
    private DelayClassifier delayClassifier;
    private SupportOrchestratorService orchestrator;

    @BeforeEach
    void setUp() {
        props = new SupportProperties("", 5000L, 5, 10, 60, 4.0);
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orderRepository = mock(OrderRepository.class);
        orderEventRepository = mock(OrderEventRepository.class);
        assignmentRepository = mock(AssignmentRepository.class);
        locationStore = mock(RiderLocationStore.class);
        etaService = mock(EtaService.class);
        aiClient = mock(AiSupportClient.class);
        interactionRepository = mock(SupportInteractionRepository.class);
        userRepository = mock(UserRepository.class);
        delayClassifier = new DelayClassifier(props, clock);

        AuthorizedSupportTools tools = new AuthorizedSupportTools(
                orderRepository, orderEventRepository, assignmentRepository, locationStore,
                etaService, delayClassifier, props, clock);

        when(interactionRepository.save(any(SupportInteraction.class))).thenAnswer(inv -> {
            SupportInteraction s = inv.getArgument(0);
            ReflectionTestUtils.setField(s, "id", UUID.randomUUID());
            return s;
        });
        when(userRepository.getReferenceById(any())).thenAnswer(inv -> user(inv.getArgument(0)));
        when(orderEventRepository.findByOrderIdOrderByOccurredAtAsc(any())).thenReturn(List.of());

        orchestrator = new SupportOrchestratorService(
                tools, aiClient, new ResponseGroundingValidator(),
                interactionRepository, userRepository,
                new ObjectMapper().registerModule(new JavaTimeModule()), clock);
    }

    @Test
    void enforcesCustomerOwnershipBeforeCallingToolsOrAi() {
        UUID ownerUserId = UUID.randomUUID();
        Order order = order(ownerUserId, OrderStatus.PREPARING, 20, NOW.minusSeconds(300), null);
        when(orderRepository.findTrackingViewById(order.getId())).thenReturn(Optional.of(order));

        AuthenticatedUser stranger = new AuthenticatedUser(UUID.randomUUID(), "x@test.local", "hash", UserRole.CUSTOMER, true);
        assertThatThrownBy(() -> orchestrator.ask(new SupportAskRequest(order.getId(), "Where is my order?"), stranger, "t1"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> {
                    AppException appEx = (AppException) ex;
                    assertThat(appEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(appEx.getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED);
                });

        verifyNoInteractions(aiClient, assignmentRepository, locationStore, etaService);
    }

    @Test
    void handlesMissingLocationMissingEtaAndUnavailableAiProviderHonestly() {
        UUID ownerUserId = UUID.randomUUID();
        Order order = order(ownerUserId, OrderStatus.READY_FOR_PICKUP, 20, NOW.minusSeconds(900), NOW.minusSeconds(60));
        when(orderRepository.findTrackingViewById(order.getId())).thenReturn(Optional.of(order));
        when(assignmentRepository.findActiveByOrderId(order.getId())).thenReturn(Optional.empty());
        when(aiClient.composeAnswer(any(), any(), any(), any())).thenReturn(Optional.empty());

        AuthenticatedUser owner = new AuthenticatedUser(ownerUserId, "a@test.local", "hash", UserRole.CUSTOMER, true);
        SupportAskResponse response = orchestrator.ask(
                new SupportAskRequest(order.getId(), "Where is my order?"), owner, "t2");

        assertThat(response.intent()).isEqualTo(SupportIntent.WHERE_IS_MY_ORDER);
        assertThat(response.aiProviderAvailable()).isFalse();
        assertThat(response.grounded()).isTrue();
        assertThat(response.answer()).contains("READY_FOR_PICKUP");
        assertThat(response.answer()).containsIgnoringCase("location is unavailable");
        assertThat(response.answer()).containsIgnoringCase("ETA is currently unavailable");
        assertThat(response.toolExecutions()).hasSize(6);
    }

    @Test
    void rejectsFabricatedAiClaimsAndFallsBackToVerifiedEvidence() {
        UUID ownerUserId = UUID.randomUUID();
        Order order = order(ownerUserId, OrderStatus.PREPARING, 20, NOW.minusSeconds(1800), null);
        when(orderRepository.findTrackingViewById(order.getId())).thenReturn(Optional.of(order));
        when(assignmentRepository.findActiveByOrderId(order.getId())).thenReturn(Optional.empty());
        when(aiClient.composeAnswer(any(), any(), any(), any()))
                .thenReturn(Optional.of(new AiSupportClient.AiCompositionResult(
                        "Good news! Your order has been delivered and there was heavy traffic; ETA is 5 minutes.",
                        "openai-compatible:test")));

        AuthenticatedUser owner = new AuthenticatedUser(ownerUserId, "a@test.local", "hash", UserRole.CUSTOMER, true);
        SupportAskResponse response = orchestrator.ask(
                new SupportAskRequest(order.getId(), "Why is my order late?"), owner, "t3");

        assertThat(response.grounded()).isTrue();
        assertThat(response.provider()).isEqualTo("evidence-fallback-guard");
        assertThat(response.delayClassification().cause()).isEqualTo(DelayCause.RESTAURANT_PREPARATION_DELAY);
        assertThat(response.answer()).doesNotContain("has been delivered");
        assertThat(response.answer()).doesNotContain("heavy traffic");
        assertThat(response.answer()).contains("RESTAURANT_PREPARATION_DELAY");
    }

    @Test
    void refusesUnsupportedQuestionsWithoutCallingAi() {
        UUID ownerUserId = UUID.randomUUID();
        Order order = order(ownerUserId, OrderStatus.CONFIRMED, 20, NOW.minusSeconds(60), null);
        when(orderRepository.findTrackingViewById(order.getId())).thenReturn(Optional.of(order));

        AuthenticatedUser owner = new AuthenticatedUser(ownerUserId, "a@test.local", "hash", UserRole.CUSTOMER, true);
        SupportAskResponse response = orchestrator.ask(
                new SupportAskRequest(order.getId(), "Write me a poem about pasta"), owner, "t4");

        assertThat(response.intent()).isEqualTo(SupportIntent.UNSUPPORTED);
        assertThat(response.toolExecutions()).isEmpty();
        verifyNoInteractions(aiClient);

        // Verify all required order status & ETA questions classify cleanly
        assertThat(SupportOrchestratorService.classifyIntent("Has my restaurant accepted my order?"))
                .isEqualTo(SupportIntent.WHERE_IS_MY_ORDER);
        assertThat(SupportOrchestratorService.classifyIntent("Is my food ready?"))
                .isEqualTo(SupportIntent.WHERE_IS_MY_ORDER);
        assertThat(SupportOrchestratorService.classifyIntent("Has the rider picked up my order?"))
                .isEqualTo(SupportIntent.WHERE_IS_MY_ORDER);
        assertThat(SupportOrchestratorService.classifyIntent("What is my estimated delivery time?"))
                .isEqualTo(SupportIntent.WHERE_IS_MY_ORDER);
        assertThat(SupportOrchestratorService.classifyIntent("Why is my order late?"))
                .isEqualTo(SupportIntent.WHY_IS_MY_ORDER_LATE);
    }

    @Test
    void classifiesAllSixDelayCausesFromActualEvidence() {
        // 1. RESTAURANT_PREPARATION_DELAY
        var sPrep = new SupportToolSnapshot.OrderStatusData(UUID.randomUUID(), "O1", "PREPARING", NOW, NOW.minusSeconds(2100), null, null, null);
        var pPrep = new SupportToolSnapshot.RestaurantPrepData(UUID.randomUUID(), "Kitchen", 20, NOW.minusSeconds(2100), null, 35L, true);
        var locNone = new SupportToolSnapshot.RiderLocationData(false, null, null, null, null, null, false, "unassigned");
        assertThat(delayClassifier.classify(sPrep, pPrep, Optional.empty(), locNone, EtaEstimate.unavailable("none")).cause())
                .isEqualTo(DelayCause.RESTAURANT_PREPARATION_DELAY);

        // 2. RIDER_ASSIGNMENT_DELAY
        var sReady = new SupportToolSnapshot.OrderStatusData(UUID.randomUUID(), "O2", "READY_FOR_PICKUP", NOW, NOW.minusSeconds(1200), NOW.minusSeconds(480), null, null);
        var pOk = new SupportToolSnapshot.RestaurantPrepData(UUID.randomUUID(), "Kitchen", 20, NOW.minusSeconds(1200), NOW.minusSeconds(480), 12L, false);
        assertThat(delayClassifier.classify(sReady, pOk, Optional.empty(), locNone, EtaEstimate.unavailable("none")).cause())
                .isEqualTo(DelayCause.RIDER_ASSIGNMENT_DELAY);

        // 3. LOCATION_SIGNAL_LOSS
        RiderAssignment assignment = assignment(order(UUID.randomUUID(), OrderStatus.OUT_FOR_DELIVERY, 20, NOW.minusSeconds(900), NOW.minusSeconds(600)), NOW.minusSeconds(500));
        var staleLoc = new SupportToolSnapshot.RiderLocationData(true, UUID.randomUUID(), 30.2, -97.7, NOW.minusSeconds(120), 120L, true, "stale");
        assertThat(delayClassifier.classify(sReady, pOk, Optional.of(assignment), staleLoc, EtaEstimate.unavailable("stale")).cause())
                .isEqualTo(DelayCause.LOCATION_SIGNAL_LOSS);

        // 4. ROUTE_CONGESTION (1000m in 500s => 2.0 m/s < 4.0 m/s threshold)
        var freshLoc = new SupportToolSnapshot.RiderLocationData(true, UUID.randomUUID(), 30.2, -97.7, NOW.minusSeconds(5), 5L, false, null);
        var congestedEta = EtaEstimate.available(NOW.plusSeconds(500), NOW.plusSeconds(450), NOW.plusSeconds(625), 500L, 1000.0, "osrm");
        assertThat(delayClassifier.classify(sReady, pOk, Optional.of(assignment), freshLoc, congestedEta).cause())
                .isEqualTo(DelayCause.ROUTE_CONGESTION);

        // 5. RIDER_MOVEMENT_DELAY (transit 1680s > ETA 300s + buffer 600s, assigned 2m after ready, speed 10 m/s = not congested)
        RiderAssignment longTransit = assignment(order(UUID.randomUUID(), OrderStatus.OUT_FOR_DELIVERY, 20, NOW.minusSeconds(2000), NOW.minusSeconds(1800)), NOW.minusSeconds(1680));
        var fastEta = EtaEstimate.available(NOW.plusSeconds(300), NOW.plusSeconds(270), NOW.plusSeconds(375), 300L, 3000.0, "osrm");
        var sTransit = new SupportToolSnapshot.OrderStatusData(UUID.randomUUID(), "O5", "OUT_FOR_DELIVERY", NOW, NOW.minusSeconds(2000), NOW.minusSeconds(1800), null, null);
        assertThat(delayClassifier.classify(sTransit, pOk, Optional.of(longTransit), freshLoc, fastEta).cause())
                .isEqualTo(DelayCause.RIDER_MOVEMENT_DELAY);

        // 6. UNKNOWN (on track, no threshold breached)
        RiderAssignment onTrackAssignment = assignment(order(UUID.randomUUID(), OrderStatus.OUT_FOR_DELIVERY, 20, NOW.minusSeconds(600), NOW.minusSeconds(180)), NOW.minusSeconds(120));
        var sOnTrack = new SupportToolSnapshot.OrderStatusData(UUID.randomUUID(), "O6", "OUT_FOR_DELIVERY", NOW, NOW.minusSeconds(600), NOW.minusSeconds(180), null, null);
        assertThat(delayClassifier.classify(sOnTrack, pOk, Optional.of(onTrackAssignment), freshLoc, fastEta).cause())
                .isEqualTo(DelayCause.UNKNOWN);
    }

    private User user(UUID id) {
        try {
            var c = User.class.getDeclaredConstructor();
            c.setAccessible(true);
            User u = c.newInstance();
            ReflectionTestUtils.setField(u, "id", id);
            return u;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Order order(UUID ownerUserId, OrderStatus status, int prepMinutes, Instant confirmedAt, Instant readyAt) {
        try {
            User owner = user(ownerUserId);

            var custCtor = Customer.class.getDeclaredConstructor();
            custCtor.setAccessible(true);
            Customer customer = custCtor.newInstance();
            ReflectionTestUtils.setField(customer, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(customer, "user", owner);

            var restCtor = Restaurant.class.getDeclaredConstructor();
            restCtor.setAccessible(true);
            Restaurant restaurant = restCtor.newInstance();
            ReflectionTestUtils.setField(restaurant, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(restaurant, "name", "Tomato Kitchen");
            ReflectionTestUtils.setField(restaurant, "prepTimeMinutes", (short) prepMinutes);

            var orderCtor = Order.class.getDeclaredConstructor();
            orderCtor.setAccessible(true);
            Order order = orderCtor.newInstance();
            ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(order, "orderNumber", "ORD-TEST-1");
            ReflectionTestUtils.setField(order, "customer", customer);
            ReflectionTestUtils.setField(order, "restaurant", restaurant);
            ReflectionTestUtils.setField(order, "status", status);
            ReflectionTestUtils.setField(order, "confirmedAt", confirmedAt);
            ReflectionTestUtils.setField(order, "readyAt", readyAt);
            ReflectionTestUtils.setField(order, "deliveryLatitude", 30.2972);
            ReflectionTestUtils.setField(order, "deliveryLongitude", -97.7431);
            return order;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private RiderAssignment assignment(Order order, Instant assignedAt) {
        try {
            var riderCtor = Rider.class.getDeclaredConstructor();
            riderCtor.setAccessible(true);
            Rider rider = riderCtor.newInstance();
            ReflectionTestUtils.setField(rider, "id", UUID.randomUUID());
            RiderAssignment a = RiderAssignment.assigned(order, rider, null, assignedAt);
            ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
            return a;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
