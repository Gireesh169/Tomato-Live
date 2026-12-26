package com.tomatolive;

import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class TomatoLiveApplicationTests {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Test
    void contextLoadsAndInfrastructureIsReachable() {
        Integer dbCheck = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        assertThat(dbCheck).isEqualTo(1);

        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            assertThat(connection.ping()).isEqualTo("PONG");
        }

        Boolean channelOpen = rabbitTemplate.execute(Channel::isOpen);
        assertThat(channelOpen).isTrue();
    }
}
