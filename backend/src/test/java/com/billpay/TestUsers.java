package com.billpay;

import com.billpay.shared.Ids;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Creates signed-in users for HTTP tests and returns their access tokens. */
public final class TestUsers {

    public static final String PASSWORD = "correct horse battery";

    private TestUsers() {
    }

    /** Registers a new customer through the API and signs them in. */
    public static String customerToken(RestTestClient client) {
        String email = uniqueEmail();
        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", PASSWORD))
                .exchange()
                .expectStatus().isCreated();
        return signIn(client, email);
    }

    /** Back-office and biller accounts are never self-registered, so tests insert them directly. */
    public static String tokenForRole(RestTestClient client, JdbcClient jdbc, PasswordEncoder encoder, String role) {
        String email = uniqueEmail();
        jdbc.sql("INSERT INTO identity.app_user (id, email, password_hash, role) VALUES (:id, :email, :hash, :role)")
                .param("id", Ids.newId())
                .param("email", email)
                .param("hash", encoder.encode(PASSWORD))
                .param("role", role)
                .update();
        return signIn(client, email);
    }

    public static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static String signIn(RestTestClient client, String email) {
        record Tokens(String accessToken) {
        }
        return client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", PASSWORD))
                .exchange()
                .expectStatus().isOk()
                .returnResult(Tokens.class)
                .getResponseBody()
                .accessToken();
    }
}
