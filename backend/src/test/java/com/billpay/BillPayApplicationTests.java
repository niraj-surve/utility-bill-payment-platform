package com.billpay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Checks that the application starts and can talk to PostgreSQL and Redis. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BillPayApplicationTests {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    StringRedisTemplate redis;

    @Test
    void contextLoads() {
    }

    @Test
    void connectsToPostgres18() {
        String version = jdbc.sql("SHOW server_version").query(String.class).single();
        assertThat(version).startsWith("18.");
    }

    @Test
    void connectsToRedis() {
        redis.opsForValue().set("billpay:test:ping", "pong");
        assertThat(redis.opsForValue().get("billpay:test:ping")).isEqualTo("pong");
    }
}
