package com.billpay.identity.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code billpay.security.jwt}.
 *
 * @param issuer          written into every token and checked on every request
 * @param accessTokenTtl  how long an access token stays valid (Security Design: 15 minutes)
 * @param privateKeyFile  PEM file with the Ed25519 private key that signs tokens
 * @param publicKeyFile   PEM file with the matching public key that verifies them
 * @param ephemeralKeys   tests only: make a fresh key pair at start-up instead of reading files
 */
@ConfigurationProperties("billpay.security.jwt")
record JwtProperties(
        @DefaultValue("billpay") String issuer,
        @DefaultValue("15m") Duration accessTokenTtl,
        String privateKeyFile,
        String publicKeyFile,
        boolean ephemeralKeys) {
}
