package com.tomatolive.schema;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies Flyway migrations V2..V8, Hibernate ddl-auto=validate across all entities,
 * coordinate check constraints, triggers, partial unique indexes, and FK/check constraints
 * against a real PostgreSQL 17 container (no PostGIS required).
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration",
        "spring.flyway.validate-on-migrate=true",
        "spring.flyway.baseline-on-migrate=false"
})
class PostgresSchemaTestcontainersTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:17-alpine"))
            .withDatabaseName("tomato_live_test")
            .withUsername("test_user")
            .withPassword("test_pass");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void allFlywayMigrationsApplyAndAllEighteenTablesExist() {
        List<String> expectedTables = List.of(
                "users",
                "customers",
                "restaurants",
                "restaurant_operating_hours",
                "riders",
                "rider_availability",
                "orders",
                "order_items",
                "payments",
                "payment_webhook_events",
                "dispatch_offers",
                "rider_assignments",
                "rider_location_history",
                "order_events",
                "outbox_events",
                "idempotency_keys",
                "refresh_tokens",
                "support_interactions"
        );

        List<String> actualTables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'",
                String.class);

        assertThat(actualTables).containsAll(expectedTables);
        assertThat(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
    }

    @Test
    void enforcesCaseInsensitiveUniqueEmailOnUsers() {
        insertUser("UniqueCase@Test.Local", "CUSTOMER");

        assertThatThrownBy(() -> insertUser("uniquecase@test.local", "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesOperatingHoursWindowAndUniqueDay() {
        UUID ownerId = insertUser("owner-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID restaurantId = insertRestaurant(ownerId);

        jdbcTemplate.update(
                "INSERT INTO restaurant_operating_hours (id, restaurant_id, day_of_week, open_time, close_time, is_closed) " +
                        "VALUES (?, ?, 1, '09:00', '22:00', false)",
                UUID.randomUUID(), restaurantId);

        // Duplicate day_of_week rejected
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO restaurant_operating_hours (id, restaurant_id, day_of_week, open_time, close_time, is_closed) " +
                        "VALUES (?, ?, 1, '10:00', '21:00', false)",
                UUID.randomUUID(), restaurantId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // open_time >= close_time rejected when open
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO restaurant_operating_hours (id, restaurant_id, day_of_week, open_time, close_time, is_closed) " +
                        "VALUES (?, ?, 2, '22:00', '09:00', false)",
                UUID.randomUUID(), restaurantId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesSafeRiderCapacityTriggers() {
        UUID userId = insertUser("rider-" + UUID.randomUUID() + "@test.local", "RIDER");
        UUID riderId = insertRider(userId, (short) 2);

        UUID availabilityId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO rider_availability (id, rider_id, status, active_order_count) VALUES (?, ?, 'ONLINE', 2)",
                availabilityId, riderId);

        // Exceeding max_concurrent_orders rejected
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE rider_availability SET active_order_count = 3 WHERE id = ?",
                availabilityId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Lowering max_concurrent_orders below active_order_count rejected
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE riders SET max_concurrent_orders = 1 WHERE id = ?",
                riderId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesOrderMoneyBalanceAndNoNegativeAmounts() {
        UUID customerUserId = insertUser("cust-" + UUID.randomUUID() + "@test.local", "CUSTOMER");
        UUID ownerUserId = insertUser("rest-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID customerId = insertCustomer(customerUserId);
        UUID restaurantId = insertRestaurant(ownerUserId);

        // Unbalanced total_amount rejected
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO orders (id, order_number, customer_id, restaurant_id, status, currency, " +
                        "subtotal_amount, delivery_fee_amount, tax_amount, discount_amount, total_amount, " +
                        "delivery_address_line, delivery_city, delivery_postal_code, delivery_latitude, delivery_longitude) " +
                        "VALUES (?, ?, ?, ?, 'PENDING_PAYMENT', 'USD', 20.00, 3.00, 2.00, 1.00, 99.00, " +
                        "'123 Main St', 'Austin', '78701', 30.2672, -97.7431)",
                UUID.randomUUID(), "ORD-BAD-" + UUID.randomUUID().toString().substring(0, 8), customerId, restaurantId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Balanced order succeeds
        UUID orderId = insertOrder(customerId, restaurantId);

        // Mismatched order item line_total rejected
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO order_items (id, order_id, menu_item_ref, item_name, quantity, unit_price, line_total) " +
                        "VALUES (?, ?, 'ITEM-1', 'Margherita', 2, 10.00, 15.00)",
                UUID.randomUUID(), orderId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesPartialUniqueActiveOrderAssignmentAndAllowsReassignmentHistory() {
        UUID customerUserId = insertUser("cust-" + UUID.randomUUID() + "@test.local", "CUSTOMER");
        UUID ownerUserId = insertUser("rest-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID riderAUserId = insertUser("ra-" + UUID.randomUUID() + "@test.local", "RIDER");
        UUID riderBUserId = insertUser("rb-" + UUID.randomUUID() + "@test.local", "RIDER");

        UUID customerId = insertCustomer(customerUserId);
        UUID restaurantId = insertRestaurant(ownerUserId);
        UUID orderId = insertOrder(customerId, restaurantId);
        UUID riderA = insertRider(riderAUserId, (short) 2);
        UUID riderB = insertRider(riderBUserId, (short) 2);

        UUID assignment1 = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO rider_assignments (id, order_id, rider_id, status) VALUES (?, ?, ?, 'ASSIGNED')",
                assignment1, orderId, riderA);

        // Second active assignment for same order MUST fail
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO rider_assignments (id, order_id, rider_id, status) VALUES (?, ?, ?, 'PICKED_UP')",
                UUID.randomUUID(), orderId, riderB))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Once first assignment is REASSIGNED, a new active assignment MUST succeed
        jdbcTemplate.update(
                "UPDATE rider_assignments SET status = 'REASSIGNED', release_reason = 'Rider unavailable' WHERE id = ?",
                assignment1);

        jdbcTemplate.update(
                "INSERT INTO rider_assignments (id, order_id, rider_id, status) VALUES (?, ?, ?, 'ASSIGNED')",
                UUID.randomUUID(), orderId, riderB);
    }

    @Test
    void enforcesDispatchOfferAndPaymentActiveUniqueness() {
        UUID customerUserId = insertUser("cust-" + UUID.randomUUID() + "@test.local", "CUSTOMER");
        UUID ownerUserId = insertUser("rest-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID riderA = insertRider(insertUser("ra-" + UUID.randomUUID() + "@test.local", "RIDER"), (short) 2);
        UUID riderB = insertRider(insertUser("rb-" + UUID.randomUUID() + "@test.local", "RIDER"), (short) 2);
        UUID orderId = insertOrder(insertCustomer(customerUserId), insertRestaurant(ownerUserId));

        Instant now = Instant.now();
        jdbcTemplate.update(
                "INSERT INTO dispatch_offers (id, order_id, rider_id, status, estimated_payout_amount, currency, offered_at, expires_at) " +
                        "VALUES (?, ?, ?, 'ACCEPTED', 5.00, 'USD', ?, ?)",
                UUID.randomUUID(), orderId, riderA, Timestamp.from(now), Timestamp.from(now.plusSeconds(60)));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO dispatch_offers (id, order_id, rider_id, status, estimated_payout_amount, currency, offered_at, expires_at) " +
                        "VALUES (?, ?, ?, 'ACCEPTED', 5.00, 'USD', ?, ?)",
                UUID.randomUUID(), orderId, riderB, Timestamp.from(now), Timestamp.from(now.plusSeconds(60))))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbcTemplate.update(
                "INSERT INTO payments (id, order_id, provider, provider_payment_id, status, amount, currency) " +
                        "VALUES (?, ?, 'stripe', ?, 'CAPTURED', 24.00, 'USD')",
                UUID.randomUUID(), orderId, "pi_" + UUID.randomUUID());

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO payments (id, order_id, provider, provider_payment_id, status, amount, currency) " +
                        "VALUES (?, ?, 'stripe', ?, 'AUTHORIZED', 24.00, 'USD')",
                UUID.randomUUID(), orderId, "pi_" + UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesAppendOnlyOrderEventsAndIdempotencyNullsNotDistinct() {
        UUID customerUserId = insertUser("cust-" + UUID.randomUUID() + "@test.local", "CUSTOMER");
        UUID ownerUserId = insertUser("rest-" + UUID.randomUUID() + "@test.local", "RESTAURANT");
        UUID orderId = insertOrder(insertCustomer(customerUserId), insertRestaurant(ownerUserId));

        UUID eventId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO order_events (id, order_id, event_type, from_status, to_status, actor_user_id, actor_role) " +
                        "VALUES (?, ?, 'ORDER_CONFIRMED', 'PENDING_PAYMENT', 'CONFIRMED', ?, 'CUSTOMER')",
                eventId, orderId, customerUserId);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE order_events SET reason = 'tampered' WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM order_events WHERE id = ?", eventId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // UNIQUE NULLS NOT DISTINCT blocks duplicate system-level idempotency keys
        String key = "sys-key-" + UUID.randomUUID();
        String hash = "a".repeat(64);
        Instant exp = Instant.now().plus(1, ChronoUnit.DAYS);
        jdbcTemplate.update(
                "INSERT INTO idempotency_keys (id, scope, idempotency_key, owner_user_id, request_hash, status, expires_at) " +
                        "VALUES (?, 'webhook', ?, NULL, ?, 'COMPLETED', ?)",
                UUID.randomUUID(), key, hash, Timestamp.from(exp));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO idempotency_keys (id, scope, idempotency_key, owner_user_id, request_hash, status, expires_at) " +
                        "VALUES (?, 'webhook', ?, NULL, ?, 'COMPLETED', ?)",
                UUID.randomUUID(), key, hash, Timestamp.from(exp)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void enforcesWebhookEventDeduplicationAndForeignKeys() {
        String eventKey = "evt_" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO payment_webhook_events (id, provider, provider_event_id, event_type, payload, processing_status) " +
                        "VALUES (?, 'stripe', ?, 'payment_intent.succeeded', '{}'::jsonb, 'RECEIVED')",
                UUID.randomUUID(), eventKey);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO payment_webhook_events (id, provider, provider_event_id, event_type, payload, processing_status) " +
                        "VALUES (?, 'stripe', ?, 'payment_intent.succeeded', '{}'::jsonb, 'RECEIVED')",
                UUID.randomUUID(), eventKey))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Non-existent FK user rejected on support_interactions
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO support_interactions (id, created_by_user_id, category, channel, status, priority, summary) " +
                        "VALUES (?, ?, 'DELIVERY_DELAY', 'IN_APP', 'OPEN', 'HIGH', 'Missing item')",
                UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void supportsLocationHistoryCoordinatesCheckConstraintsAndRetentionPurge() {
        UUID riderId = insertRider(insertUser("gps-" + UUID.randomUUID() + "@test.local", "RIDER"), (short) 1);
        Instant oldTime = Instant.now().minus(45, ChronoUnit.DAYS);
        Instant freshTime = Instant.now().minus(1, ChronoUnit.MINUTES);

        UUID oldId = UUID.randomUUID();
        UUID freshId = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO rider_location_history (id, rider_id, latitude, longitude, accuracy_meters, speed_mps, heading_degrees, recorded_at) " +
                        "VALUES (?, ?, 30.2672, -97.7431, 5.50, 8.20, 180.00, ?)",
                oldId, riderId, Timestamp.from(oldTime));

        jdbcTemplate.update(
                "INSERT INTO rider_location_history (id, rider_id, latitude, longitude, accuracy_meters, speed_mps, heading_degrees, recorded_at) " +
                        "VALUES (?, ?, 30.2672, -97.7331, 4.00, 6.00, 90.00, ?)",
                freshId, riderId, Timestamp.from(freshTime));

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO rider_location_history (id, rider_id, latitude, longitude, recorded_at) " +
                        "VALUES (?, ?, 95.0, -97.7331, ?)",
                UUID.randomUUID(), riderId, Timestamp.from(freshTime)))
                .isInstanceOf(DataIntegrityViolationException.class);

        Long purged = jdbcTemplate.queryForObject(
                "SELECT purge_expired_rider_location_history(INTERVAL '30 days', 100)",
                Long.class);
        assertThat(purged).isEqualTo(1L);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rider_location_history WHERE rider_id = ?",
                Integer.class, riderId);
        assertThat(remaining).isEqualTo(1);
    }

    private UUID insertUser(String email, String role) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO users (id, email, password_hash, full_name, role, enabled) VALUES (?, ?, ?, 'Test User', ?, true)",
                id, email, "$2a$04$dummyhashedpasswordvalueforschematesting0000000000000", role);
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
                        "VALUES (?, ?, ?, 'Test Kitchen', '1 Market St', 'Austin', '78701', 'US', " +
                        "30.2672, -97.7431, 'America/Chicago', 'ACTIVE', 20, true)",
                id, ownerUserId, "kitchen-" + id.toString().substring(0, 8));
        return id;
    }

    private UUID insertRider(UUID userId, short maxConcurrentOrders) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO riders (id, user_id, phone, vehicle_type, onboarding_status, max_concurrent_orders) " +
                        "VALUES (?, ?, ?, 'SCOOTER', 'ACTIVE', ?)",
                id, userId, "+1" + Math.abs(id.hashCode()), maxConcurrentOrders);
        return id;
    }

    private UUID insertOrder(UUID customerId, UUID restaurantId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO orders (id, order_number, customer_id, restaurant_id, status, currency, " +
                        "subtotal_amount, delivery_fee_amount, tax_amount, discount_amount, total_amount, " +
                        "delivery_address_line, delivery_city, delivery_postal_code, delivery_latitude, delivery_longitude) " +
                        "VALUES (?, ?, ?, ?, 'PENDING_PAYMENT', 'USD', 20.00, 3.00, 2.00, 1.00, 24.00, " +
                        "'123 Main St', 'Austin', '78701', 30.2672, -97.7431)",
                id, "ORD-" + id.toString().substring(0, 12), customerId, restaurantId);
        return id;
    }
}
