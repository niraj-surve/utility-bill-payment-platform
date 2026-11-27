package com.billpay.identity;

import static com.billpay.identity.RegistrationTests.GOOD_PASSWORD;
import static com.billpay.identity.RegistrationTests.uniqueEmail;

import com.billpay.TestcontainersConfiguration;
import com.billpay.shared.Ids;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-ID-1/2/3: sign in, use the access token, and role checks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class LoginTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void signInAndReadOwnProfile() {
        String email = uniqueEmail();
        register(email);

        client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email.toUpperCase(), "password", GOOD_PASSWORD))  // email case does not matter
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.access_token").isNotEmpty()
                .jsonPath("$.token_type").isEqualTo("Bearer")
                .jsonPath("$.expires_in").isEqualTo(900);

        String token = accessToken(email);
        client.get().uri("/api/v1/me")
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.email").isEqualTo(email)
                .jsonPath("$.role").isEqualTo("CUSTOMER");
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameAnswer() {
        String email = uniqueEmail();
        register(email);

        for (Map<String, String> attempt : new Map[] {
                Map.of("email", email, "password", "wrong password!"),
                Map.of("email", uniqueEmail(), "password", GOOD_PASSWORD)}) {
            client.post().uri("/api/v1/auth/login")
                    .body(attempt)
                    .exchange()
                    .expectStatus().isUnauthorized()
                    .expectBody()
                    .jsonPath("$.code").isEqualTo("INVALID_CREDENTIALS")
                    .jsonPath("$.detail").isEqualTo("The email or password is wrong.");
        }
    }

    @Test
    void deactivatedAccountCannotSignIn() {
        String email = uniqueEmail();
        register(email);
        jdbc.sql("UPDATE identity.app_user SET status = 'DEACTIVATED' WHERE email = :email")
                .param("email", email).update();

        client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void lockedAccountGets423() {
        String email = uniqueEmail();
        register(email);
        jdbc.sql("UPDATE identity.app_user SET status = 'LOCKED' WHERE email = :email")
                .param("email", email).update();

        client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isEqualTo(423)
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void invalidTokenIsUnauthenticated() {
        client.get().uri("/api/v1/me")
                .header("Authorization", "Bearer not-a-real-token")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHENTICATED");
    }

    @Test
    void otherRolesCannotUseCustomerEndpoints() {
        String email = uniqueEmail();
        jdbc.sql("""
                INSERT INTO identity.app_user (id, email, password_hash, role)
                VALUES (:id, :email, :hash, 'OPERATOR')
                """)
                .param("id", Ids.newId())
                .param("email", email)
                .param("hash", passwordEncoder.encode(GOOD_PASSWORD))
                .update();

        client.get().uri("/api/v1/me")
                .header("Authorization", "Bearer " + accessToken(email))
                .exchange()
                .expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    private void register(String email) {
        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isCreated();
    }

    private String accessToken(String email) {
        LoginResponse response = client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isOk()
                .returnResult(LoginResponse.class)
                .getResponseBody();
        return response.accessToken();
    }

    record LoginResponse(String accessToken, String tokenType, long expiresIn) {
    }
}
