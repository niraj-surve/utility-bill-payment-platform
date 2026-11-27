package com.billpay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestcontainersConfiguration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-ID-1 through the real HTTP API, against a real PostgreSQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class RegistrationTests {

    static final String GOOD_PASSWORD = "correct horse battery";

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Test
    void registersACustomerAndReturnsTheProfile() {
        String email = uniqueEmail();

        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "phone", "+919876543210", "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().location("/api/v1/me")
                .expectBody()
                .jsonPath("$.id").isNotEmpty()
                .jsonPath("$.email").isEqualTo(email)
                .jsonPath("$.phone").isEqualTo("+919876543210")
                .jsonPath("$.role").isEqualTo("CUSTOMER")
                .jsonPath("$.locale").isEqualTo("en-IN")
                .jsonPath("$.created_at").isNotEmpty()          // snake_case JSON
                .jsonPath("$.password_hash").doesNotExist();
    }

    @Test
    void storesAnArgon2idHashNeverThePassword() {
        String email = uniqueEmail();
        register(email, GOOD_PASSWORD);

        String hash = jdbc.sql("SELECT password_hash FROM identity.app_user WHERE email = :email")
                .param("email", email).query(String.class).single();

        assertThat(hash).startsWith("$argon2id$v=19$m=19456,t=2,p=1$").doesNotContain(GOOD_PASSWORD);
    }

    @Test
    void emailIsStoredInLowerCaseAndCannotRegisterTwice() {
        String email = uniqueEmail();
        register(email.toUpperCase(), GOOD_PASSWORD);

        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("EMAIL_ALREADY_REGISTERED");
    }

    @Test
    void rejectsAShortPassword() {
        expectInvalidField(Map.of("email", uniqueEmail(), "password", "short1"), "password");
    }

    @Test
    void rejectsACommonPassword() {
        expectInvalidField(Map.of("email", uniqueEmail(), "password", "Password@123"), "password");
    }

    @Test
    void rejectsAnInvalidEmail() {
        expectInvalidField(Map.of("email", "not-an-email", "password", GOOD_PASSWORD), "email");
    }

    @Test
    void rejectsAnInvalidPhone() {
        expectInvalidField(Map.of("email", uniqueEmail(), "phone", "12ab", "password", GOOD_PASSWORD), "phone");
    }

    private void register(String email, String password) {
        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", password))
                .exchange()
                .expectStatus().isCreated();
    }

    private void expectInvalidField(Map<String, String> body, String field) {
        client.post().uri("/api/v1/auth/register")
                .body(body)
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody()
                .jsonPath("$.code").isEqualTo("VALIDATION_FAILED")
                .jsonPath("$.errors[0].field").isEqualTo(field)
                .jsonPath("$.errors[0].message").isNotEmpty();
    }

    static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }
}
