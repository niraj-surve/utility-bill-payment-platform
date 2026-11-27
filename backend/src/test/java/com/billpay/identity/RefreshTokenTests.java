package com.billpay.identity;

import static com.billpay.identity.RegistrationTests.GOOD_PASSWORD;
import static com.billpay.identity.RegistrationTests.uniqueEmail;
import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestcontainersConfiguration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-ID-2 and Security Design T3/T18: rotating refresh tokens, reuse detection, logout, CSRF guard. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class RefreshTokenTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Test
    void loginSetsASafeCookieAndKeepsTheTokenOutOfTheBodyForBrowsers() {
        String email = registered();

        var result = client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isOk()
                .expectBody(Tokens.class).returnResult();

        String cookie = result.getResponseHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(cookie).startsWith("billpay_refresh=")
                .contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth", "Max-Age=604800");
        assertThat(result.getResponseBody().refreshToken()).isNull();
    }

    @Test
    void apiClientsGetTheRefreshTokenInTheBody() {
        assertThat(login(registered()).refreshToken()).isNotBlank();
    }

    @Test
    void databaseHoldsOnlyAHashOfTheToken() {
        String email = registered();
        String token = login(email).refreshToken();

        String stored = jdbc.sql("""
                SELECT token_hash FROM identity.refresh_token t JOIN identity.app_user u ON u.id = t.user_id
                WHERE u.email = :email
                """).param("email", email).query(String.class).single();
        assertThat(stored).hasSize(64).isNotEqualTo(token);
    }

    @Test
    void refreshWithTheCookieRotatesBothTokens() {
        String first = login(registered()).refreshToken();

        var result = client.post().uri("/api/v1/auth/refresh")
                .header("X-Client", "web")
                .cookie("billpay_refresh", first)
                .exchange()
                .expectStatus().isOk()
                .expectBody(Tokens.class).returnResult();

        assertThat(result.getResponseBody().accessToken()).isNotBlank();
        assertThat(cookieValue(result)).isNotBlank().isNotEqualTo(first);
    }

    @Test
    void reusingAnOldTokenRevokesTheWholeFamily() {
        String first = login(registered()).refreshToken();
        String second = refresh(first).expectStatus().isOk()
                .expectBody(Tokens.class).returnResult().getResponseBody().refreshToken();

        // An attacker replays the first token: refused, and the cookie is deleted...
        refresh(first).expectStatus().isUnauthorized()
                .expectHeader().value(HttpHeaders.SET_COOKIE, cookie -> assertThat(cookie).contains("Max-Age=0"))
                .expectBody().jsonPath("$.code").isEqualTo("UNAUTHENTICATED");

        // ...and the real user's current token stops working too, forcing a fresh sign-in.
        refresh(second).expectStatus().isUnauthorized();
    }

    @Test
    void expiredTokenIsRefused() {
        String email = registered();
        String token = login(email).refreshToken();
        jdbc.sql("""
                UPDATE identity.refresh_token SET expires_at = now() - interval '1 minute'
                WHERE user_id = (SELECT id FROM identity.app_user WHERE email = :email)
                """).param("email", email).update();

        refresh(token).expectStatus().isUnauthorized();
    }

    @Test
    void deactivatedUserCannotRefresh() {
        String email = registered();
        String token = login(email).refreshToken();
        jdbc.sql("UPDATE identity.app_user SET status = 'DEACTIVATED' WHERE email = :email")
                .param("email", email).update();

        refresh(token).expectStatus().isUnauthorized();
    }

    @Test
    void refreshWithoutTheClientHeaderIsRefused() {
        String token = login(registered()).refreshToken();

        // What a forged cross-site request looks like: the cookie, but no custom header.
        client.post().uri("/api/v1/auth/refresh")
                .cookie("billpay_refresh", token)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void logoutEndsTheSession() {
        Tokens tokens = login(registered());

        client.post().uri("/api/v1/auth/logout")
                .header("Authorization", "Bearer " + tokens.accessToken())
                .header("X-Client", "web")
                .cookie("billpay_refresh", tokens.refreshToken())
                .exchange()
                .expectStatus().isNoContent()
                .expectHeader().value(HttpHeaders.SET_COOKIE, cookie -> assertThat(cookie).contains("Max-Age=0"));

        refresh(tokens.refreshToken()).expectStatus().isUnauthorized();
    }

    @Test
    void logoutNeedsASignedInUser() {
        client.post().uri("/api/v1/auth/logout")
                .header("X-Client", "web")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    private String registered() {
        String email = uniqueEmail();
        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isCreated();
        return email;
    }

    private Tokens login(String email) {
        return client.post().uri("/api/v1/auth/login")
                .header("X-Client", "api")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isOk()
                .expectBody(Tokens.class).returnResult().getResponseBody();
    }

    private RestTestClient.ResponseSpec refresh(String token) {
        return client.post().uri("/api/v1/auth/refresh")
                .header("X-Client", "api")
                .body(Map.of("refresh_token", token))
                .exchange();
    }

    private static String cookieValue(EntityExchangeResult<?> result) {
        String header = result.getResponseHeaders().getFirst(HttpHeaders.SET_COOKIE);
        return header.substring(header.indexOf('=') + 1, header.indexOf(';'));
    }

    record Tokens(String accessToken, String tokenType, long expiresIn, String refreshToken) {
    }
}
