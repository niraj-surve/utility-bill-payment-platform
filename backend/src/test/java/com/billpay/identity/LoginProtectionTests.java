package com.billpay.identity;

import static com.billpay.identity.RegistrationTests.GOOD_PASSWORD;
import static com.billpay.identity.RegistrationTests.uniqueEmail;
import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.TestcontainersConfiguration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Security Design T2 and the lockout rules, with small limits so the tests run fast:
 * 3 failures lock an account for 2 seconds, and one IP may try 8 times per window.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "billpay.security.login-protection.max-failures-per-account=3",
        "billpay.security.login-protection.lock-duration=2s",
        "billpay.security.login-protection.max-attempts-per-ip=8"})
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class LoginProtectionTests {

    static final String WRONG = "not the right password";

    @Autowired
    RestTestClient client;

    @Autowired
    StringRedisTemplate redis;

    @BeforeEach
    void emptyRedis() {
        // This test class has its own throwaway Redis; start each test with no counters.
        redis.execute(connection -> {
            connection.serverCommands().flushAll();
            return null;
        }, true);
    }

    @Test
    void repeatedFailuresLockTheAccountEvenForTheRightPassword() {
        String email = registered();

        login(email, WRONG).expectStatus().isUnauthorized();
        login(email, WRONG).expectStatus().isUnauthorized();
        login(email, WRONG).expectStatus().isEqualTo(423)           // the third failure locks it
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_LOCKED");

        login(email, GOOD_PASSWORD).expectStatus().isEqualTo(423)   // even the right password waits
                .expectHeader().value(HttpHeaders.RETRY_AFTER, seconds -> assertThat(Integer.parseInt(seconds)).isBetween(1, 2));
    }

    @Test
    void theLockEndsOnItsOwn() throws InterruptedException {
        String email = registered();
        for (int i = 0; i < 3; i++) {
            login(email, WRONG);
        }
        login(email, GOOD_PASSWORD).expectStatus().isEqualTo(423);

        Thread.sleep(2_200);   // lock-duration is 2 seconds in this test

        login(email, GOOD_PASSWORD).expectStatus().isOk();
    }

    @Test
    void aSuccessfulSignInResetsTheFailureCount() {
        String email = registered();

        login(email, WRONG).expectStatus().isUnauthorized();
        login(email, WRONG).expectStatus().isUnauthorized();
        login(email, GOOD_PASSWORD).expectStatus().isOk();
        login(email, WRONG).expectStatus().isUnauthorized();
        login(email, WRONG).expectStatus().isUnauthorized();        // only 2 since the success: not locked
    }

    @Test
    void unknownEmailsLockTheSameWaySoTheyRevealNothing() {
        String nobody = uniqueEmail();

        login(nobody, WRONG).expectStatus().isUnauthorized();
        login(nobody, WRONG).expectStatus().isUnauthorized();
        login(nobody, WRONG).expectStatus().isEqualTo(423);
    }

    @Test
    void oneLockedAccountDoesNotAffectAnother() {
        String victim = registered();
        String other = registered();
        for (int i = 0; i < 3; i++) {
            login(victim, WRONG);
        }

        login(other, GOOD_PASSWORD).expectStatus().isOk();
    }

    @Test
    void oneIpAddressCannotTryTooOften() {
        for (int i = 0; i < 8; i++) {
            login(uniqueEmail(), WRONG).expectStatus().isUnauthorized();
        }

        login(uniqueEmail(), WRONG).expectStatus().isEqualTo(429)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectBody().jsonPath("$.code").isEqualTo("RATE_LIMITED");
    }

    private String registered() {
        String email = uniqueEmail();
        client.post().uri("/api/v1/auth/register")
                .body(Map.of("email", email, "password", GOOD_PASSWORD))
                .exchange()
                .expectStatus().isCreated();
        return email;
    }

    private RestTestClient.ResponseSpec login(String email, String password) {
        return client.post().uri("/api/v1/auth/login")
                .body(Map.of("email", email, "password", password))
                .exchange();
    }
}
