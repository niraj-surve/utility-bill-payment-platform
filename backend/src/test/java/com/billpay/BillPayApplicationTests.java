package com.billpay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Checks that the application starts and can talk to PostgreSQL. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BillPayApplicationTests {

    @Autowired
    JdbcClient jdbc;

    @Test
    void contextLoads() {
    }

    @Test
    void connectsToPostgres18() {
        String version = jdbc.sql("SHOW server_version").query(String.class).single();
        assertThat(version).startsWith("18.");
    }
}
