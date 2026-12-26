package com.tomatolive;

import com.tomatolive.config.DevRabbitMqConnectivityConfig;
import com.tomatolive.modules.rider.location.NearbyRider;
import com.tomatolive.modules.rider.location.RedisRiderLocationStore;
import com.tomatolive.modules.rider.location.RiderLocationStore;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies live native PostgreSQL, Redis (StringRedisTemplate round-trip with cleanup),
 * and RabbitMQ (tomato.events -> tomato.connection.test publish/consume) connectivity
 * without Docker or in-memory fakes.
 */
@SpringBootTest
@ActiveProfiles("dev")
class LocalInfrastructureConnectivityTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Test
    void verifiesLivePostgresRedisAndRabbitMqConnectivity() {
        // 1. PostgreSQL connectivity (tomato_live)
        String dbName = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo("tomato_live");

        // 2. Redis write / read / verify / delete using unique temp key
        String tempKey = "tomato:connectivity:test:" + UUID.randomUUID();
        String expectedValue = "ok-" + UUID.randomUUID();
        try {
            stringRedisTemplate.opsForValue().set(tempKey, expectedValue, Duration.ofSeconds(60));
            String actualValue = stringRedisTemplate.opsForValue().get(tempKey);
            assertThat(actualValue).isEqualTo(expectedValue);
        } finally {
            stringRedisTemplate.delete(tempKey);
        }
        assertThat(stringRedisTemplate.hasKey(tempKey)).isFalse();

        // 3. RabbitMQ durable exchange/queue/binding publish & consume
        amqpAdmin.purgeQueue(DevRabbitMqConnectivityConfig.TEST_QUEUE, false);
        String payload = "ping-" + UUID.randomUUID();
        rabbitTemplate.convertAndSend(
                DevRabbitMqConnectivityConfig.TEST_EXCHANGE,
                DevRabbitMqConnectivityConfig.TEST_ROUTING_KEY,
                payload);

        Object received = rabbitTemplate.receiveAndConvert(DevRabbitMqConnectivityConfig.TEST_QUEUE, 5000);
        assertThat(received).isEqualTo(payload);

        // 4. Controlled Redis GEO rider verification (cleaned up in finally)
        UUID testRiderId = UUID.randomUUID();
        Instant now = Instant.now();
        try {
            RiderLocationStore.IngestOutcome outcome = riderLocationStore.recordLocationAtomic(
                    testRiderId, 16.5062, 80.6480, 1L, now, now,
                    new BigDecimal("8.5"), new BigDecimal("5.0"), new BigDecimal("90.0"));
            assertThat(outcome).isEqualTo(RiderLocationStore.IngestOutcome.ACCEPTED);

            List<NearbyRider> nearby = riderLocationStore.findNearbyOnlineRiders(
                    16.5070, 80.6480, 2000.0, 20, now.minusSeconds(60));
            assertThat(nearby).anySatisfy(r -> {
                assertThat(r.riderId()).isEqualTo(testRiderId);
                assertThat(r.distanceMeters()).isBetween(50.0, 200.0);
            });
        } finally {
            riderLocationStore.removeRider(testRiderId);
            stringRedisTemplate.delete(RedisRiderLocationStore.META_PREFIX + testRiderId);
        }

        // 5. Verify PostgreSQL dispatch concurrency guardrails (partial unique indexes & triggers) exist
        Integer activeOrderIdx = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'rider_assignments' AND indexname = 'uq_rider_assignments_active_order'",
                Integer.class);
        Integer pendingOfferIdx = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'dispatch_offers' AND indexname = 'uq_dispatch_offers_pending_order'",
                Integer.class);
        Integer capacityTrigger = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_trigger WHERE tgname = 'trg_enforce_rider_capacity'",
                Integer.class);
        assertThat(activeOrderIdx).isEqualTo(1);
        assertThat(pendingOfferIdx).isEqualTo(1);
        assertThat(capacityTrigger).isEqualTo(1);
    }
}
