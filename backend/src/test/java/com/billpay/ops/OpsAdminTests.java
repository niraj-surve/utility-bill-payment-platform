package com.billpay.ops;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Supervisor administration: billers and accounts, all audited. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class OpsAdminTests {

    static final String WATER = "019ac400-0000-7000-8000-000000000002";

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder encoder;

    String operator;
    String supervisor;

    @BeforeEach
    void staff() {
        operator = TestUsers.tokenForRole(client, jdbc, encoder, "OPERATOR");
        supervisor = TestUsers.tokenForRole(client, jdbc, encoder, "SUPERVISOR");
    }

    @Test
    void aSupervisorDisablesABillerAndAnOperatorCannot() {
        try {
            patchBiller(operator, "DISABLED").expectStatus().isForbidden();
            patchBiller(supervisor, "DISABLED").expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("DISABLED");

            client.get().uri("/api/v1/ops/billers").header("Authorization", "Bearer " + operator).exchange()
                    .expectStatus().isOk().expectBody().jsonPath("$.items[?(@.id == '" + WATER + "')].status").isEqualTo(java.util.List.of("DISABLED"));
            assertThat(jdbc.sql("SELECT count(*) FROM audit.audit_event WHERE action = 'BILLER_STATUS_CHANGED' AND entity_id = :id")
                    .param("id", WATER).query(Long.class).single()).isGreaterThanOrEqualTo(1);
        } finally {
            patchBiller(supervisor, "ACTIVE").expectStatus().isOk();
        }
    }

    @Test
    void aCreatedOperatorCanSignIn() {
        String email = TestUsers.uniqueEmail();

        createUser(Map.of("email", email, "role", "OPERATOR", "initial_password", "a long staff passphrase"))
                .expectStatus().isCreated().expectBody().jsonPath("$.role").isEqualTo("OPERATOR");

        client.post().uri("/api/v1/auth/login").body(Map.of("email", email, "password", "a long staff passphrase"))
                .exchange().expectStatus().isOk();
    }

    @Test
    void staffCannotCreateCustomersAndBillerUsersNeedABiller() {
        createUser(Map.of("email", TestUsers.uniqueEmail(), "role", "CUSTOMER", "initial_password", "a long staff passphrase"))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("role");
        createUser(Map.of("email", TestUsers.uniqueEmail(), "role", "BILLER_USER", "initial_password", "a long staff passphrase"))
                .expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("biller_id");
    }

    @Test
    void deactivationAnonymisesTheAccountAndEndsItsSessions() {
        String email = TestUsers.uniqueEmail();
        client.post().uri("/api/v1/auth/register").body(Map.of("email", email, "phone", "+919876543210", "password", TestUsers.PASSWORD))
                .exchange().expectStatus().isCreated();
        client.post().uri("/api/v1/auth/login").header("X-Client", "api").body(Map.of("email", email, "password", TestUsers.PASSWORD))
                .exchange().expectStatus().isOk();
        UUID id = jdbc.sql("SELECT id FROM identity.app_user WHERE email = :e").param("e", email).query(UUID.class).single();

        client.patch().uri("/api/v1/ops/users/" + id).header("Authorization", "Bearer " + supervisor).body(Map.of("status", "DEACTIVATED"))
                .exchange().expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("DEACTIVATED");

        Map<String, Object> row = jdbc.sql("SELECT email, phone FROM identity.app_user WHERE id = :id").param("id", id).query().singleRow();
        assertThat((String) row.get("email")).startsWith("deactivated+").doesNotContain(email);
        assertThat(row.get("phone")).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM identity.refresh_token WHERE user_id = :id AND revoked_at IS NULL").param("id", id)
                .query(Long.class).single()).isZero();
        client.post().uri("/api/v1/auth/login").body(Map.of("email", email, "password", TestUsers.PASSWORD))
                .exchange().expectStatus().isUnauthorized();
    }

    private RestTestClient.ResponseSpec patchBiller(String token, String status) {
        return client.patch().uri("/api/v1/ops/billers/" + WATER).header("Authorization", "Bearer " + token)
                .body(Map.of("status", status)).exchange();
    }

    private RestTestClient.ResponseSpec createUser(Map<String, String> body) {
        return client.post().uri("/api/v1/ops/users").header("Authorization", "Bearer " + supervisor).body(body).exchange();
    }
}
