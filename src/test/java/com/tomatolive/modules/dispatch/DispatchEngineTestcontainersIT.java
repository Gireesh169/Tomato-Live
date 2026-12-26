package com.tomatolive.modules.dispatch;

import com.tomatolive.modules.dispatch.event.OrderReadyEvent;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.NoEligibleRiderException;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end Testcontainers stress test running against real PostgreSQL 17,
 * Redis 7, and RabbitMQ 4 with 100 riders and 300 concurrent order dispatch attempts.
 */
@SpringBootTest
@Testcontainers
class DispatchEngineTestcontainersIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:17-alpine"))
            .withDatabaseName("tomato_dispatch_test")
            .withUsername("test_user")
            .withPassword("test_pass");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", "test_redis_pass");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbitmq = new RabbitMQContainer(
            DockerImageName.parse("rabbitmq:4-management-alpine"));

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.password", () -> "test_redis_pass");
        registry.add("app.security.jwt.secret",
                () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWYwMTIzNDU2Nzg5YWJjZGVm");
        registry.add("app.payments.webhook.secret", () -> "testcontainers-webhook-secret");
        registry.add("app.dispatch.max-candidates", () -> "100");
        registry.add("app.dispatch.outbox.poll-interval-ms", () -> "60000");
        registry.add("app.dispatch.offer-expiry-scan-ms", () -> "60000");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RiderLocationStore locationStore;

    @Autowired
    private DispatchService dispatchService;

    @Test
    void enforcesZeroDoubleAssignmentsAndZeroCapacityViolationsWithRealContainers() throws Exception {
        Instant now = Instant.now();
        UUID ownerUser = insertUser("owner-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID restaurantId = insertRestaurant(ownerUser);
        UUID customerUser = insertUser("cust-" + UUID.randomUUID() + "@test.local", "CUSTOMER");
        UUID customerId = insertCustomer(customerUser);

        for (int i = 0; i < 100; i++) {
            UUID riderUser = insertUser("rider-" + i + "-" + UUID.randomUUID() + "@test.local", "RIDER");
            UUID riderId = insertRider(riderUser, "+1555" + String.format("%06d", i), (short) 2);
            jdbcTemplate.update(
                    "INSERT INTO rider_availability (id, rider_id, status, active_order_count, last_heartbeat_at) " +
                            "VALUES (?, ?, 'ONLINE', 0, ?)",
                    UUID.randomUUID(), riderId, Timestamp.from(now));
            double delta = i * 0.0005;
            locationStore.recordLocationAtomic(riderId, 30.2672 + delta, -97.7431 + delta, 1L, now, now, null, null, null);
        }

        List<UUID> orderIds = new ArrayList<>(300);
        for (int i = 0; i < 300; i++) {
            orderIds.add(insertReadyOrder(customerId, restaurantId));
        }

        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch ready = new CountDownLatch(orderIds.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (UUID orderId : orderIds) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    try {
                        dispatchService.processOrderReadyEvent(
                                new OrderReadyEvent(orderId, restaurantId, 0, now, "tc-" + orderId));
                    } catch (NoEligibleRiderException ignored) {
                        // Expected once 100 riders * 2 capacity = 200 slots are exhausted.
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        Integer capacityViolations = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                  FROM rider_availability ra
                  JOIN riders r ON r.id = ra.rider_id
                 WHERE ra.active_order_count > r.max_concurrent_orders
                    OR ra.active_order_count < 0
                """, Integer.class);
        Integer doublePendingOrders = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM dispatch_offers
                     WHERE status = 'PENDING'
                     GROUP BY order_id
                    HAVING COUNT(*) > 1
                ) dup
                """, Integer.class);
        Integer doubleAssignments = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT order_id FROM rider_assignments
                     WHERE status IN ('ASSIGNED', 'PICKED_UP')
                     GROUP BY order_id
                    HAVING COUNT(*) > 1
                ) dup
                """, Integer.class);
        Integer pendingOffers = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM dispatch_offers WHERE status = 'PENDING'", Integer.class);

        assertThat(capacityViolations).isZero();
        assertThat(doublePendingOrders).isZero();
        assertThat(doubleAssignments).isZero();
        assertThat(pendingOffers).isEqualTo(200);
    }

    private UUID insertUser(String email, String role) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO users (id, email, password_hash, full_name, role, enabled) VALUES (?, ?, ?, 'User', ?, true)",
                id, email, "$2a$04$dummyhashvaluefortestcontainersonly000000000000000000", role);
        return id;
    }

    private UUID insertCustomer(UUID userId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO customers (id, user_id) VALUES (?, ?)", id, userId);
        return id;
    }

    private UUID insertRestaurant(UUID ownerUserId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO restaurants (id, owner_user_id, slug, name, address_line, city, postal_code, " +
                        "country_code, latitude, longitude, timezone, status, prep_time_minutes, accepting_orders) " +
                        "VALUES (?, ?, ?, 'Dispatch Kitchen', '1 Main St', 'Austin', '78701', 'US', " +
                        "30.2672, -97.7431, 'America/Chicago', 'ACTIVE', 15, true)",
                id, ownerUserId, "dk-" + id.toString().substring(0, 8));
        return id;
    }

    private UUID insertRider(UUID userId, String phone, short maxConcurrentOrders) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO riders (id, user_id, phone, vehicle_type, onboarding_status, max_concurrent_orders) " +
                        "VALUES (?, ?, ?, 'SCOOTER', 'ACTIVE', ?)",
                id, userId, phone, maxConcurrentOrders);
        return id;
    }

    private UUID insertReadyOrder(UUID customerId, UUID restaurantId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO orders (id, order_number, customer_id, restaurant_id, status, currency, " +
                        "subtotal_amount, delivery_fee_amount, tax_amount, discount_amount, total_amount, " +
                        "delivery_address_line, delivery_city, delivery_postal_code, delivery_latitude, delivery_longitude) " +
                        "VALUES (?, ?, ?, ?, 'READY_FOR_PICKUP', 'USD', 20.00, 5.00, 2.00, 0.00, 27.00, " +
                        "'2 Main St', 'Austin', '78701', 30.2672, -97.7331)",
                id, "ORD-" + id.toString().substring(0, 12), customerId, restaurantId);
        return id;
    }
}
