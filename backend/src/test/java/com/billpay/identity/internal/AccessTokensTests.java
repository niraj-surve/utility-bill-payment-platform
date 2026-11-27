package com.billpay.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.identity.Role;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;

/** Unit tests: no Spring, no database. Every way of forging or replaying a token must fail. */
class AccessTokensTests {

    static final Duration TTL = Duration.ofMinutes(15);
    final JwtKeys keys = keys();
    final AccessTokens tokens = new AccessTokens(keys, "billpay", TTL, Clock.systemUTC());
    final UserAccount user = new UserAccount(UUID.randomUUID(), "asha@example.com", null, "hash",
            Role.CUSTOMER, UserAccount.Status.ACTIVE, "en-IN", 0, Instant.now());

    @Test
    void issuedTokenCarriesTheUserAndRole() {
        Jwt jwt = tokens.decode(tokens.issue(user).value());

        assertThat(jwt.getSubject()).isEqualTo(user.id().toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(jwt.getId()).isNotBlank();
        assertThat(jwt.getHeaders()).containsEntry("alg", "EdDSA").containsEntry("kid", keys.keyId());
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(TTL);
    }

    @Test
    void changingTheRoleBreaksTheSignature() {
        String[] parts = tokens.issue(user).value().split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.replace("CUSTOMER", "SUPERVISOR").getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> tokens.decode(parts[0] + "." + forged + "." + parts[2]))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        KeyPair other = JwtKeys.generate();
        // Same key id, different key: the signature check must still catch it.
        AccessTokens attacker = new AccessTokens(new JwtKeys(other.getPrivate(), other.getPublic(), keys.keyId()),
                "billpay", TTL, Clock.systemUTC());

        assertThatThrownBy(() -> tokens.decode(attacker.issue(user).value())).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Clock anHourAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
        String old = new AccessTokens(keys, "billpay", TTL, anHourAgo).issue(user).value();

        assertThatThrownBy(() -> tokens.decode(old)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        String foreign = new AccessTokens(keys, "someone-else", TTL, Clock.systemUTC()).issue(user).value();

        assertThatThrownBy(() -> tokens.decode(foreign)).isInstanceOf(JwtException.class);
    }

    @Test
    void unsignedTokenIsRejected() {
        String header = b64("{\"alg\":\"none\",\"kid\":\"" + keys.keyId() + "\"}");
        String payload = b64("{\"iss\":\"billpay\",\"sub\":\"" + user.id() + "\",\"role\":\"SUPERVISOR\"}");

        assertThatThrownBy(() -> tokens.decode(header + "." + payload + ".")).isInstanceOf(JwtException.class);
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> tokens.decode("not-a-token")).isInstanceOf(JwtException.class);
    }

    private static JwtKeys keys() {
        KeyPair pair = JwtKeys.generate();
        return JwtKeys.checked(pair.getPrivate(), pair.getPublic());
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
