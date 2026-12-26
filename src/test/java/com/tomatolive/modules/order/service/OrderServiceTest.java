package com.tomatolive.modules.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.customer.repository.CustomerRepository;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.order.api.dto.CreateOrderRequest;
import com.tomatolive.modules.order.api.dto.OrderResponse;
import com.tomatolive.modules.order.api.dto.UpdateOrderStatusRequest;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderItem;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderItemRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.platform.service.IdempotencyService;
import com.tomatolive.modules.restaurant.domain.MenuItem;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.repository.MenuItemRepository;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import com.tomatolive.modules.rider.domain.Rider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T16:00:00Z");

    private OrderRepository orderRepository;
    private OrderItemRepository orderItemRepository;
    private OrderEventRepository orderEventRepository;
    private CustomerRepository customerRepository;
    private RestaurantRepository restaurantRepository;
    private MenuItemRepository menuItemRepository;
    private PaymentRepository paymentRepository;
    private AssignmentRepository assignmentRepository;
    private OutboxEventRepository outboxEventRepository;
    private UserRepository userRepository;
    private IdempotencyService idempotencyService;
    private DispatchService dispatchService;
    private ObjectMapper objectMapper;
    private OrderService service;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        orderItemRepository = mock(OrderItemRepository.class);
        orderEventRepository = mock(OrderEventRepository.class);
        customerRepository = mock(CustomerRepository.class);
        restaurantRepository = mock(RestaurantRepository.class);
        menuItemRepository = mock(MenuItemRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        assignmentRepository = mock(AssignmentRepository.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        userRepository = mock(UserRepository.class);
        idempotencyService = mock(IdempotencyService.class);
        dispatchService = mock(DispatchService.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

        PaymentWebhookProperties payProps = new PaymentWebhookProperties(
                "test-placeholder-secret", "default", Duration.ofMinutes(5), 1048576);
        service = new OrderService(
                orderRepository, orderItemRepository, orderEventRepository,
                customerRepository, restaurantRepository, menuItemRepository,
                paymentRepository, assignmentRepository, outboxEventRepository,
                userRepository, idempotencyService, dispatchService,
                mock(com.tomatolive.modules.dispatch.service.RiderCapacityReservationService.class),
                new com.tomatolive.modules.rider.config.RiderLocationProperties(
                        Duration.ofSeconds(60), Duration.ofSeconds(30), 10000, 3000, 25000,
                        new com.tomatolive.modules.rider.config.RiderLocationProperties.BatchProperties(1000, 100, 2000)),
                payProps,
                objectMapper, mock(org.springframework.context.ApplicationEventPublisher.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new BigDecimal("25.00"), new BigDecimal("0.05"));
    }

    @Test
    void createsOrderWithServerSideTotalsSnapshotAndIdempotencyCompletion() {
        User custUser = user(UserRole.CUSTOMER);
        Customer customer = customer(custUser);
        User restUser = user(UserRole.RESTAURANT);
        Restaurant restaurant = restaurant(restUser);
        MenuItem item = menuItem(restaurant, "Paneer Tikka", new BigDecimal("200.00"), "INR");

        UUID keyRecordId = UUID.randomUUID();
        when(idempotencyService.acquire(eq("ORDER_CREATE"), eq("idem-1"), eq(custUser.getId()), anyString(), any()))
                .thenReturn(new IdempotencyService.ReservationResult(true, keyRecordId, null, null));
        when(customerRepository.findByUserId(custUser.getId())).thenReturn(Optional.of(customer));
        when(restaurantRepository.findById(restaurant.getId())).thenReturn(Optional.of(restaurant));
        when(menuItemRepository.findByRestaurantIdAndIdIn(eq(restaurant.getId()), anyList()))
                .thenReturn(List.of(item));
        when(userRepository.getReferenceById(custUser.getId())).thenReturn(custUser);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(o, "createdAt", NOW);
            ReflectionTestUtils.setField(o, "updatedAt", NOW);
            return o;
        });
        when(orderItemRepository.save(any(OrderItem.class))).thenAnswer(inv -> {
            OrderItem oi = inv.getArgument(0);
            ReflectionTestUtils.setField(oi, "id", UUID.randomUUID());
            return oi;
        });
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            return p;
        });
        when(orderEventRepository.save(any(OrderEvent.class))).thenAnswer(inv -> {
            OrderEvent ev = inv.getArgument(0);
            ReflectionTestUtils.setField(ev, "id", UUID.randomUUID());
            return ev;
        });

        CreateOrderRequest req = new CreateOrderRequest(
                restaurant.getId(),
                List.of(new CreateOrderRequest.OrderItemRequest(item.getId(), 2, "Extra spicy")),
                "12 MG Road", "Vijayawada", "520001", 16.5062, 80.6480, "Ring bell");

        OrderService.CreationResult result = service.createOrder(req, "idem-1", AuthenticatedUser.from(custUser), "t-1");

        assertThat(result.replayed()).isFalse();
        assertThat(result.response().id()).isNotNull();
        assertThat(result.response().status()).isEqualTo("PLACED");
        assertThat(result.response().subtotal()).isEqualByComparingTo("400.00");
        assertThat(result.response().tax()).isEqualByComparingTo("20.00");
        assertThat(result.response().deliveryFee()).isEqualByComparingTo("25.00");
        assertThat(result.response().total()).isEqualByComparingTo("445.00");
        assertThat(result.response().paymentStatus()).isEqualTo("PENDING");
        assertThat(result.response().items()).hasSize(1);
        assertThat(result.response().timeline()).hasSize(1);
        verify(idempotencyService).complete(eq(keyRecordId), eq(201), anyString());
        verify(outboxEventRepository).save(any());
    }

    @Test
    void replaysCachedOrderOnDuplicateIdempotencyKeyAndRejectsPayloadMismatch() throws Exception {
        User custUser = user(UserRole.CUSTOMER);
        UUID existingOrderId = UUID.randomUUID();
        OrderResponse cached = new OrderResponse(
                existingOrderId, "TL-1", UUID.randomUUID(), UUID.randomUUID(),
                "PLACED", "PENDING_PAYMENT", "PENDING", "INR",
                new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("100.00"), "Addr", "City", "520001", 16.5, 80.6, null,
                List.of(), List.of(), NOW, NOW);

        CreateOrderRequest req = new CreateOrderRequest(
                UUID.randomUUID(),
                List.of(new CreateOrderRequest.OrderItemRequest(UUID.randomUUID(), 1, null)),
                "Addr", "City", "520001", 16.5, 80.6, null);

        when(idempotencyService.acquire(eq("ORDER_CREATE"), eq("idem-dup"), eq(custUser.getId()), anyString(), any()))
                .thenReturn(new IdempotencyService.ReservationResult(
                        false, UUID.randomUUID(), 201, objectMapper.writeValueAsString(cached)));

        OrderService.CreationResult replay = service.createOrder(req, "idem-dup", AuthenticatedUser.from(custUser), "t-2");
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.response().id()).isEqualTo(existingOrderId);
        verify(orderRepository, never()).save(any());

        when(idempotencyService.acquire(eq("ORDER_CREATE"), eq("idem-conflict"), eq(custUser.getId()), anyString(), any()))
                .thenThrow(new AppException(HttpStatus.CONFLICT, ApiErrorCode.IDEMPOTENCY_KEY_CONFLICT, "conflict"));

        assertThatThrownBy(() -> service.createOrder(req, "idem-conflict", AuthenticatedUser.from(custUser), "t-3"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.IDEMPOTENCY_KEY_CONFLICT));
    }

    @Test
    void enforcesOwnershipPaymentGateAndStateMachineTransitions() {
        User ownerCust = user(UserRole.CUSTOMER);
        User otherCust = user(UserRole.CUSTOMER);
        User ownerRest = user(UserRole.RESTAURANT);
        User otherRest = user(UserRole.RESTAURANT);
        User assignedRiderUser = user(UserRole.RIDER);
        User unassignedRiderUser = user(UserRole.RIDER);

        Customer customer = customer(ownerCust);
        Restaurant restaurant = restaurant(ownerRest);
        Order order = Order.place(
                "TL-STATE", customer, restaurant, "INR",
                new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                "Addr", "City", "520001", 16.5, 80.6, null, NOW);
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());

        when(orderRepository.findDetailedById(order.getId())).thenReturn(Optional.of(order));
        when(orderRepository.findByIdWithRestaurantForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId())).thenReturn(List.of());
        when(orderEventRepository.findByOrderIdOrderByOccurredAtAsc(order.getId())).thenReturn(List.of());
        when(paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId())).thenReturn(List.of());
        when(userRepository.getReferenceById(any())).thenAnswer(inv -> user(UserRole.RESTAURANT));

        // 1. Cross-customer view denied
        assertThatThrownBy(() -> service.getOrder(order.getId(), AuthenticatedUser.from(otherCust)))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // 2. Other restaurant cannot update
        assertThatThrownBy(() -> service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("ACCEPTED", null),
                AuthenticatedUser.from(otherRest), "t-r"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // 3. Owning restaurant blocked until verified CAPTURED payment exists
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(eq(order.getId()), anyList()))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("ACCEPTED", null),
                AuthenticatedUser.from(ownerRest), "t-unpaid"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.PAYMENT_REQUIRED));

        // 4. Once paid and CONFIRMED, READY delegates to DispatchService
        Payment captured = Payment.captured(order, "default", "pi_1", new BigDecimal("100.00"), "INR", NOW);
        when(paymentRepository.findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(eq(order.getId()), anyList()))
                .thenReturn(Optional.of(captured));
        order.markConfirmed(NOW);
        service.updateStatus(order.getId(), new UpdateOrderStatusRequest("READY", null),
                AuthenticatedUser.from(ownerRest), "t-ready");
        verify(dispatchService).markOrderReadyAndEnqueue(order.getId(), "t-ready");

        // 5. Invalid direct jump CONFIRMED -> DELIVERED rejected for admin
        assertThatThrownBy(() -> service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("DELIVERED", null),
                AuthenticatedUser.from(user(UserRole.ADMIN)), "t-bad"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getCode()).isEqualTo(ApiErrorCode.INVALID_ORDER_TRANSITION));

        // 6. Unassigned rider blocked; assigned rider can mark PICKED_UP -> DELIVERED
        order.markReadyForPickup(NOW);
        Rider rider = newRider(assignedRiderUser);
        RiderAssignment assignment = RiderAssignment.assigned(order, rider, null, NOW);
        when(assignmentRepository.findActiveByOrderId(order.getId())).thenReturn(Optional.of(assignment));

        assertThatThrownBy(() -> service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("PICKED_UP", null),
                AuthenticatedUser.from(unassignedRiderUser), "t-ur"))
                .isInstanceOf(AppException.class)
                .satisfies(ex -> assertThat(((AppException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        OrderResponse pickedUp = service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("PICKED_UP", null),
                AuthenticatedUser.from(assignedRiderUser), "t-pu");
        assertThat(pickedUp.status()).isEqualTo("PICKED_UP");

        OrderResponse delivered = service.updateStatus(
                order.getId(), new UpdateOrderStatusRequest("DELIVERED", null),
                AuthenticatedUser.from(assignedRiderUser), "t-del");
        assertThat(delivered.status()).isEqualTo("DELIVERED");
    }

    @Test
    void mapsChallengeContractOrderStatusesBidirectionally() {
        assertThat(OrderStatus.parseContractStatus("PLACED")).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(OrderStatus.parseContractStatus("ACCEPTED")).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(OrderStatus.parseContractStatus("READY")).isEqualTo(OrderStatus.READY_FOR_PICKUP);
        assertThat(OrderStatus.parseContractStatus("PICKED_UP")).isEqualTo(OrderStatus.OUT_FOR_DELIVERY);
        assertThat(OrderStatus.parseContractStatus("DELIVERED")).isEqualTo(OrderStatus.DELIVERED);
        assertThat(OrderStatus.READY_FOR_PICKUP.toContractStatus()).isEqualTo("READY");
    }

    private User user(UserRole role) {
        User u = new User(UUID.randomUUID() + "@test.local", "hash", "Test", role);
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        return u;
    }

    private Customer customer(User user) {
        Customer c = new Customer(user);
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        return c;
    }

    private Restaurant restaurant(User owner) {
        Restaurant r = Restaurant.active(owner, "slug-" + UUID.randomUUID(), "Test Rest",
                "1 St", "City", "520001", "IN", 16.5, 80.6, "Asia/Kolkata", (short) 20);
        ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
        return r;
    }

    private MenuItem menuItem(Restaurant r, String name, BigDecimal price, String currency) {
        MenuItem m = new MenuItem(r, name, "desc", price, currency, true);
        ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
        return m;
    }

    private Rider newRider(User user) {
        try {
            var ctor = Rider.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Rider r = ctor.newInstance();
            ReflectionTestUtils.setField(r, "id", UUID.randomUUID());
            ReflectionTestUtils.setField(r, "user", user);
            return r;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
