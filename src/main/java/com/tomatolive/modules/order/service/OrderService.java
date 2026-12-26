package com.tomatolive.modules.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.tomatolive.modules.dispatch.service.RiderCapacityReservationService;
import com.tomatolive.modules.rider.config.RiderLocationProperties;
import com.tomatolive.modules.order.api.dto.CreateOrderRequest;
import com.tomatolive.modules.order.api.dto.OrderResponse;
import com.tomatolive.modules.order.api.dto.UpdateOrderStatusRequest;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.order.domain.OrderEvent;
import com.tomatolive.modules.order.domain.OrderItem;
import com.tomatolive.modules.order.domain.OrderStateMachine;
import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.order.repository.OrderEventRepository;
import com.tomatolive.modules.order.repository.OrderItemRepository;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.payment.config.PaymentWebhookProperties;
import com.tomatolive.modules.payment.domain.Payment;
import com.tomatolive.modules.payment.domain.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.platform.domain.OutboxEvent;
import com.tomatolive.modules.platform.repository.OutboxEventRepository;
import com.tomatolive.modules.platform.service.IdempotencyService;
import com.tomatolive.modules.restaurant.domain.MenuItem;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.repository.MenuItemRepository;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import com.tomatolive.modules.tracking.event.TrackingDomainEvents;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private static final String IDEMPOTENCY_SCOPE = "ORDER_CREATE";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final List<PaymentStatus> ACTIVE_PAYMENT_STATUSES = List.of(PaymentStatus.CAPTURED);

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderEventRepository orderEventRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final PaymentRepository paymentRepository;
    private final AssignmentRepository assignmentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final UserRepository userRepository;
    private final IdempotencyService idempotencyService;
    private final DispatchService dispatchService;
    private final RiderCapacityReservationService capacityReservationService;
    private final RiderLocationProperties riderLocationProperties;
    private final PaymentWebhookProperties paymentProperties;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final BigDecimal defaultDeliveryFee;
    private final BigDecimal taxRate;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            OrderEventRepository orderEventRepository,
            CustomerRepository customerRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            PaymentRepository paymentRepository,
            AssignmentRepository assignmentRepository,
            OutboxEventRepository outboxEventRepository,
            UserRepository userRepository,
            IdempotencyService idempotencyService,
            DispatchService dispatchService,
            RiderCapacityReservationService capacityReservationService,
            RiderLocationProperties riderLocationProperties,
            PaymentWebhookProperties paymentProperties,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            @Value("${app.orders.default-delivery-fee:0.00}") BigDecimal defaultDeliveryFee,
            @Value("${app.orders.tax-rate:0.00}") BigDecimal taxRate) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderEventRepository = orderEventRepository;
        this.customerRepository = customerRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.paymentRepository = paymentRepository;
        this.assignmentRepository = assignmentRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.userRepository = userRepository;
        this.idempotencyService = idempotencyService;
        this.dispatchService = dispatchService;
        this.capacityReservationService = capacityReservationService;
        this.riderLocationProperties = riderLocationProperties;
        this.paymentProperties = paymentProperties;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.defaultDeliveryFee = defaultDeliveryFee.setScale(2, RoundingMode.HALF_UP);
        this.taxRate = taxRate;
    }

    public record CreationResult(OrderResponse response, boolean replayed) {
    }

    @Transactional
    public CreationResult createOrder(
            CreateOrderRequest request,
            String idempotencyKey,
            AuthenticatedUser principal,
            String traceId) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() != UserRole.CUSTOMER && principal.role() != UserRole.ADMIN) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Only customers can place orders");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key header is required");
        }
        String cleanKey = idempotencyKey.trim();
        if (cleanKey.length() > 191) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key header must be at most 191 characters");
        }

        String canonicalPayload = canonicalizeCreateRequest(request);
        IdempotencyService.ReservationResult reservation = idempotencyService.acquire(
                IDEMPOTENCY_SCOPE, cleanKey, principal.id(), canonicalPayload, IDEMPOTENCY_TTL);
        if (!reservation.acquired()) {
            try {
                OrderResponse cached = objectMapper.readValue(reservation.cachedBody(), OrderResponse.class);
                return new CreationResult(cached, true);
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Failed to deserialize cached idempotent order response", ex);
            }
        }

        Customer customer = customerRepository.findByUserId(principal.id())
                .orElseGet(() -> {
                    User user = userRepository.findById(principal.id())
                            .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.CUSTOMER_NOT_FOUND,
                                    "Customer profile not found for authenticated user"));
                    return customerRepository.save(new Customer(user));
                });
        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RESTAURANT_NOT_FOUND,
                        "Restaurant not found"));
        if (!restaurant.isAcceptingOrders()) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.VALIDATION_ERROR,
                    "Restaurant is not currently accepting orders");
        }

        List<UUID> requestedIds = request.items().stream()
                .map(CreateOrderRequest.OrderItemRequest::menuItemId)
                .distinct()
                .toList();
        Map<UUID, MenuItem> menuById = menuItemRepository
                .findByRestaurantIdAndIdIn(restaurant.getId(), requestedIds).stream()
                .collect(Collectors.toMap(MenuItem::getId, Function.identity()));

        BigDecimal subtotal = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        String currency = null;
        List<OrderItemSpec> itemSpecs = new ArrayList<>(request.items().size());
        for (CreateOrderRequest.OrderItemRequest itemReq : request.items()) {
            MenuItem menuItem = menuById.get(itemReq.menuItemId());
            if (menuItem == null || !menuItem.isAvailable()) {
                throw new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.MENU_ITEM_NOT_FOUND,
                        "Menu item not found or unavailable: " + itemReq.menuItemId());
            }
            if (currency == null) {
                currency = menuItem.getCurrency().trim();
            } else if (!currency.equals(menuItem.getCurrency().trim())) {
                throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                        "All menu items in an order must share the same currency");
            }
            BigDecimal lineTotal = menuItem.getPrice().multiply(BigDecimal.valueOf(itemReq.quantity()))
                    .setScale(2, RoundingMode.HALF_UP);
            subtotal = subtotal.add(lineTotal);
            itemSpecs.add(new OrderItemSpec(menuItem, itemReq.quantity(), itemReq.specialInstructions()));
        }

        BigDecimal tax = subtotal.multiply(taxRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal discount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        Instant now = clock.instant();
        String orderNumber = "TL-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();

        double deliveryLat = request.deliveryLatitude();
        double deliveryLng = request.deliveryLongitude();
        if (!Double.isFinite(deliveryLat) || !Double.isFinite(deliveryLng)
                || deliveryLat < -90.0 || deliveryLat > 90.0
                || deliveryLng < -180.0 || deliveryLng > 180.0) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR,
                    "Delivery coordinates must be finite values within valid latitude/longitude bounds");
        }
        double roundedLat = BigDecimal.valueOf(deliveryLat).setScale(6, RoundingMode.HALF_UP).doubleValue();
        double roundedLng = BigDecimal.valueOf(deliveryLng).setScale(6, RoundingMode.HALF_UP).doubleValue();

        Order order = orderRepository.save(Order.place(
                orderNumber,
                customer,
                restaurant,
                currency,
                subtotal,
                defaultDeliveryFee,
                tax,
                discount,
                request.deliveryAddressLine().trim(),
                request.deliveryCity().trim(),
                request.deliveryPostalCode().trim(),
                roundedLat,
                roundedLng,
                request.customerNotes(),
                now));

        List<OrderItem> savedItems = new ArrayList<>(itemSpecs.size());
        for (OrderItemSpec spec : itemSpecs) {
            savedItems.add(orderItemRepository.save(OrderItem.create(
                    order,
                    spec.menuItem().getId().toString(),
                    spec.menuItem().getName(),
                    spec.quantity(),
                    spec.menuItem().getPrice(),
                    spec.specialInstructions(),
                    "{}")));
        }

        Payment pendingPayment = paymentRepository.save(Payment.pending(
                order, paymentProperties.provider(), order.getTotalAmount(), currency));

        User actorUser = userRepository.getReferenceById(principal.id());
        OrderEvent placedEvent = orderEventRepository.save(OrderEvent.actorEvent(
                order,
                "ORDER_PLACED",
                null,
                order.getStatus().name(),
                actorUser,
                principal.role().name(),
                "Order placed; awaiting verified payment",
                toJson(Map.of(
                        "orderNumber", orderNumber,
                        "total", order.getTotalAmount().toPlainString(),
                        "paymentId", pendingPayment.getId() != null ? pendingPayment.getId().toString() : "")),
                traceId,
                now));

        outboxEventRepository.save(OutboxEvent.pending(
                "ORDER",
                order.getId(),
                "order.placed",
                toJson(Map.of(
                        "orderId", order.getId().toString(),
                        "customerId", customer.getId().toString(),
                        "restaurantId", restaurant.getId().toString(),
                        "status", order.getStatus().toContractStatus(),
                        "total", order.getTotalAmount().toPlainString(),
                        "currency", currency,
                        "traceId", traceId != null ? traceId : "")),
                toJson(Map.of("traceId", traceId != null ? traceId : "")),
                now));

        OrderResponse response = OrderResponse.from(
                order, pendingPayment.getStatus().name(), savedItems, List.of(placedEvent));
        idempotencyService.complete(reservation.recordId(), HttpStatus.CREATED.value(), toJson(response));
        return new CreationResult(response, false);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId, AuthenticatedUser principal) {
        Order order = orderRepository.findDetailedById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));
        assertCanViewOrder(order, principal);
        return buildResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> listCustomerOrders(UUID customerId, AuthenticatedUser principal) {
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.CUSTOMER_NOT_FOUND,
                        "Customer not found"));
        if (principal == null || (principal.role() != UserRole.ADMIN
                && !(principal.role() == UserRole.CUSTOMER && customer.getUser().getId().equals(principal.id())))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot view another customer's orders");
        }
        return orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(this::buildResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> listRestaurantOrders(UUID restaurantId, AuthenticatedUser principal) {
        Restaurant restaurant = restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RESTAURANT_NOT_FOUND,
                        "Restaurant not found"));
        if (principal == null || (principal.role() != UserRole.ADMIN
                && !(principal.role() == UserRole.RESTAURANT && restaurant.getOwnerUser().getId().equals(principal.id())))) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "You cannot view another restaurant's orders");
        }
        return orderRepository.findByRestaurantIdOrderByCreatedAtDesc(restaurantId).stream()
                .map(this::buildResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<OrderResponse> listAdminOrders(Pageable pageable, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() != UserRole.ADMIN) {
            throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Only administrators can view all platform orders");
        }
        return orderRepository.findAllByOrderByCreatedAtDesc(pageable).map(this::buildResponse);
    }

    @Transactional
    public OrderResponse updateStatus(
            UUID orderId,
            UpdateOrderStatusRequest request,
            AuthenticatedUser principal,
            String traceId) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }

        OrderStatus target;
        try {
            target = OrderStatus.parseContractStatus(request.status());
        } catch (IllegalArgumentException ex) {
            throw new AppException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_ERROR, ex.getMessage());
        }

        Order order = orderRepository.findDetailedById(orderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.ORDER_NOT_FOUND,
                        "Order not found"));
        // Acquire pessimistic lock for safe concurrent transitions
        order = orderRepository.findByIdWithRestaurantForUpdate(order.getId()).orElse(order);

        authorizeAndVerifyTransition(order, target, principal);

        Instant now = clock.instant();
        UUID customerUserId = order.getCustomer() != null && order.getCustomer().getUser() != null
                ? order.getCustomer().getUser().getId() : null;
        if (target == OrderStatus.READY_FOR_PICKUP) {
            // Reuses DispatchService to transition READY_FOR_PICKUP, record ORDER_READY, and enqueue outbox atomically.
            OrderStateMachine.assertCanTransition(order.getStatus(), OrderStatus.READY_FOR_PICKUP);
            dispatchService.markOrderReadyAndEnqueue(order.getId(), traceId);
            eventPublisher.publishEvent(new TrackingDomainEvents.OrderStatusChangedEvent(
                    order.getId(), customerUserId, OrderStatus.READY_FOR_PICKUP));
            Order refreshed = orderRepository.findDetailedById(order.getId()).orElse(order);
            return buildResponse(refreshed);
        }

        OrderStatus previous = order.getStatus();
        // Idempotent accept if payment webhook already transitioned order PENDING_PAYMENT -> CONFIRMED
        if (target == OrderStatus.CONFIRMED && previous == OrderStatus.CONFIRMED) {
            return buildResponse(order);
        }

        order.transitionTo(target, request.reason(), now);
        if (target == OrderStatus.OUT_FOR_DELIVERY || target == OrderStatus.DELIVERED) {
            assignmentRepository.findActiveByOrderId(order.getId()).ifPresent(assignment -> {
                if (target == OrderStatus.OUT_FOR_DELIVERY) {
                    assignment.markPickedUp(now);
                    assignmentRepository.save(assignment);
                } else {
                    assignment.markDelivered(now);
                    assignmentRepository.save(assignment);
                    capacityReservationService.release(
                            assignment.getRider().getId(),
                            now,
                            now.minus(riderLocationProperties.heartbeatTimeout()));
                }
            });
        }
        User actorUser = userRepository.getReferenceById(principal.id());
        orderEventRepository.save(OrderEvent.actorEvent(
                order,
                "ORDER_" + target.toContractStatus(),
                previous.name(),
                target.name(),
                actorUser,
                principal.role().name(),
                request.reason() != null ? request.reason() : "Order status updated",
                toJson(Map.of("contractStatus", target.toContractStatus())),
                traceId,
                now));

        outboxEventRepository.save(OutboxEvent.pending(
                "ORDER",
                order.getId(),
                "order.status." + target.toContractStatus().toLowerCase(),
                toJson(Map.of(
                        "orderId", order.getId().toString(),
                        "fromStatus", previous.toContractStatus(),
                        "toStatus", target.toContractStatus(),
                        "traceId", traceId != null ? traceId : "")),
                toJson(Map.of("traceId", traceId != null ? traceId : "")),
                now));

        eventPublisher.publishEvent(new TrackingDomainEvents.OrderStatusChangedEvent(
                order.getId(), customerUserId, target));

        return buildResponse(order);
    }

    private void authorizeAndVerifyTransition(Order order, OrderStatus target, AuthenticatedUser principal) {
        UserRole role = principal.role();
        if (role == UserRole.ADMIN) {
            return;
        }

        switch (role) {
            case CUSTOMER -> {
                if (!order.getCustomer().getUser().getId().equals(principal.id())) {
                    throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                            "You cannot update another customer's order");
                }
                if (target != OrderStatus.CANCELLED
                        || (order.getStatus() != OrderStatus.PENDING_PAYMENT
                        && order.getStatus() != OrderStatus.CONFIRMED)) {
                    throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.INVALID_ORDER_TRANSITION,
                            "Customers may only cancel orders before preparation begins");
                }
            }
            case RESTAURANT -> {
                if (!order.getRestaurant().getOwnerUser().getId().equals(principal.id())) {
                    throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                            "You cannot update another restaurant's order");
                }
                if (target != OrderStatus.CONFIRMED
                        && target != OrderStatus.PREPARING
                        && target != OrderStatus.READY_FOR_PICKUP
                        && target != OrderStatus.REJECTED) {
                    throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                            "Restaurants cannot transition orders to " + target.toContractStatus());
                }
                if (target != OrderStatus.REJECTED) {
                    boolean paid = paymentRepository
                            .findFirstByOrderIdAndStatusInOrderByCreatedAtDesc(order.getId(), ACTIVE_PAYMENT_STATUSES)
                            .isPresent();
                    if (!paid) {
                        throw new AppException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCode.PAYMENT_REQUIRED,
                                "Verified payment is required before restaurant can accept or prepare an order");
                    }
                }
            }
            case RIDER -> {
                Optional<RiderAssignment> active = assignmentRepository.findActiveByOrderId(order.getId());
                if (active.isEmpty() || !active.get().getRider().getUser().getId().equals(principal.id())) {
                    throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                            "Only the assigned rider can update delivery status");
                }
                if (target != OrderStatus.OUT_FOR_DELIVERY && target != OrderStatus.DELIVERED) {
                    throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                            "Riders can only transition orders to PICKED_UP or DELIVERED");
                }
            }
            default -> throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                    "Not authorized to update order status");
        }
    }

    private void assertCanViewOrder(Order order, AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        if (principal.role() == UserRole.ADMIN) {
            return;
        }
        if (principal.role() == UserRole.CUSTOMER
                && order.getCustomer().getUser().getId().equals(principal.id())) {
            return;
        }
        if (principal.role() == UserRole.RESTAURANT
                && order.getRestaurant().getOwnerUser().getId().equals(principal.id())) {
            return;
        }
        if (principal.role() == UserRole.RIDER) {
            Optional<RiderAssignment> active = assignmentRepository.findActiveByOrderId(order.getId());
            if (active.isPresent() && active.get().getRider().getUser().getId().equals(principal.id())) {
                return;
            }
        }
        throw new AppException(HttpStatus.FORBIDDEN, ApiErrorCode.ACCESS_DENIED,
                "You are not authorized to view this order");
    }

    private OrderResponse buildResponse(Order order) {
        String paymentStatus = paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .findFirst()
                .map(p -> p.getStatus().name())
                .orElse(PaymentStatus.PENDING.name());
        List<OrderItem> items = orderItemRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        List<OrderEvent> events = orderEventRepository.findByOrderIdOrderByOccurredAtAsc(order.getId());
        return OrderResponse.from(order, paymentStatus, items, events);
    }

    private String canonicalizeCreateRequest(CreateOrderRequest request) {
        List<Map<String, Object>> normalizedItems = request.items().stream()
                .sorted(Comparator.comparing(i -> i.menuItemId().toString()))
                .map(i -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("menuItemId", i.menuItemId().toString());
                    m.put("quantity", i.quantity());
                    m.put("specialInstructions", i.specialInstructions() != null ? i.specialInstructions().trim() : "");
                    return m;
                })
                .toList();

        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("restaurantId", request.restaurantId().toString());
        canonical.put("items", normalizedItems);
        canonical.put("deliveryAddressLine", request.deliveryAddressLine().trim());
        canonical.put("deliveryCity", request.deliveryCity().trim());
        canonical.put("deliveryPostalCode", request.deliveryPostalCode().trim());
        canonical.put("deliveryLatitude", request.deliveryLatitude());
        canonical.put("deliveryLongitude", request.deliveryLongitude());
        canonical.put("customerNotes", request.customerNotes() != null ? request.customerNotes().trim() : "");
        return toJson(canonical);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize order payload", ex);
        }
    }

    private record OrderItemSpec(MenuItem menuItem, int quantity, String specialInstructions) {
    }
}
