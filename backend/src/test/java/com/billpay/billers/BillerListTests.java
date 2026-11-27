package com.billpay.billers;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-BL-1: GET /billers lists billers with category and status, for customers only. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BillerListTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void customerSeesTheElectricityBiller() {
        client.get().uri("/api/v1/billers")
                .header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().cacheControl(org.springframework.http.CacheControl
                        .maxAge(java.time.Duration.ofMinutes(5)).cachePrivate())
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(3)
                // Sorted by name: Mock Broadband, Mock Electricity Board, Mock Water Board.
                .jsonPath("$.items[1].id").isEqualTo("019ac400-0000-7000-8000-000000000001")
                .jsonPath("$.items[1].code").isEqualTo("MOCK_ELECTRICITY")
                .jsonPath("$.items[1].name").isEqualTo("Mock Electricity Board")
                .jsonPath("$.items[1].category").isEqualTo("ELECTRICITY")
                .jsonPath("$.items[1].status").isEqualTo("ACTIVE")
                .jsonPath("$.items[0].code").isEqualTo("MOCK_BROADBAND")
                .jsonPath("$.items[2].code").isEqualTo("MOCK_WATER");
    }

    @Test
    void filtersByCategory() {
        client.get().uri("/api/v1/billers?category=WATER")
                .header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.items[0].name").isEqualTo("Mock Water Board");
    }

    @Test
    void unknownCategoryIsAValidationError() {
        client.get().uri("/api/v1/billers?category=GAS")
                .header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void needsASignedInUser() {
        client.get().uri("/api/v1/billers").exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void otherRolesAreForbidden() {
        String operator = TestUsers.tokenForRole(client, jdbc, passwordEncoder, "OPERATOR");

        client.get().uri("/api/v1/billers")
                .header("Authorization", "Bearer " + operator)
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }
}
