package com.billpay.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.shared.Ids;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-ID-5: a biller user is bound to one biller, carried in the signed access token. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BillerUserTests {

    static final UUID ELECTRICITY_BILLER = UUID.fromString("019ac400-0000-7000-8000-000000000001");

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    void billerUsersTokenCarriesTheirBiller() {
        String email = insertBillerUser(ELECTRICITY_BILLER);

        String payload = claims(login(email).expectStatus().isOk()
                .returnResult(Tokens.class).getResponseBody().accessToken());

        assertThat(payload).contains("\"role\":\"BILLER_USER\"")
                .contains("\"biller_id\":\"" + ELECTRICITY_BILLER + "\"");
    }

    @Test
    void billerUserWithoutABillerCannotSignIn() {
        String email = insertBillerUser(null);

        login(email).expectStatus().isForbidden()
                .expectBody().jsonPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void customerTokenHasNoBiller() {
        assertThat(claims(TestUsers.customerToken(client))).doesNotContain("biller_id");
    }

    @Test
    void oneLoginCannotBelongToTwoBillers() {
        String email = insertBillerUser(ELECTRICITY_BILLER);
        UUID userId = jdbc.sql("SELECT id FROM identity.app_user WHERE email = :email")
                .param("email", email).query(UUID.class).single();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql(
                        "INSERT INTO identity.biller_user (id, user_id, biller_id) VALUES (:id, :userId, :billerId)")
                .param("id", Ids.newId()).param("userId", userId).param("billerId", UUID.randomUUID())
                .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private String insertBillerUser(UUID billerId) {
        String email = TestUsers.uniqueEmail();
        UUID userId = Ids.newId();
        jdbc.sql("INSERT INTO identity.app_user (id, email, password_hash, role) VALUES (:id, :email, :hash, 'BILLER_USER')")
                .param("id", userId).param("email", email).param("hash", passwordEncoder.encode(TestUsers.PASSWORD))
                .update();
        if (billerId != null) {
            jdbc.sql("INSERT INTO identity.biller_user (id, user_id, biller_id) VALUES (:id, :userId, :billerId)")
                    .param("id", Ids.newId()).param("userId", userId).param("billerId", billerId)
                    .update();
        }
        return email;
    }

    private RestTestClient.ResponseSpec login(String email) {
        return client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", TestUsers.PASSWORD))
                .exchange();
    }

    /** The middle part of a JWT is base64url-encoded JSON: the claims. */
    private static String claims(String jwt) {
        return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
    }

    record Tokens(String accessToken) {
    }
}
