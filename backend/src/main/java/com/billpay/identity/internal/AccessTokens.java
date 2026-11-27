package com.billpay.identity.internal;

import com.billpay.shared.Ids;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;

/**
 * Issues and checks access tokens (FR-ID-2): signed JWTs (EdDSA) valid for 15 minutes, with the
 * claims {@code sub} (user id), {@code role}, {@code jti} (unique token id) and, for biller users
 * only, {@code biller_id} (FR-ID-5: their biller comes from the signed token, never the request). There is no
 * server-side session: the signature alone proves the token came from us and was not changed.
 * <p>
 * Implements Spring Security's {@link JwtDecoder}, so the bearer-token filter calls
 * {@link #decode} on every request.
 */
class AccessTokens implements JwtDecoder {

    record Issued(String value, Duration expiresIn) {
    }

    private final JwtKeys keys;
    private final String issuer;
    private final Duration ttl;
    private final Clock clock;
    private final Ed25519Jws.Signer signer;
    private final Ed25519Jws.Verifier verifier;
    private final OAuth2TokenValidator<Jwt> validator;
    private final Converter<Map<String, Object>, Map<String, Object>> claimConverter =
            MappedJwtClaimSetConverter.withDefaults(Map.of());

    AccessTokens(JwtKeys keys, String issuer, Duration ttl, Clock clock) {
        this.keys = keys;
        this.issuer = issuer;
        this.ttl = ttl;
        this.clock = clock;
        this.signer = new Ed25519Jws.Signer(keys.privateKey());
        this.verifier = new Ed25519Jws.Verifier(keys.publicKey());

        JwtTimestampValidator expiry = new JwtTimestampValidator(Duration.ofSeconds(30)); // small clock skew
        expiry.setClock(clock);
        this.validator = new DelegatingOAuth2TokenValidator<>(expiry, new JwtIssuerValidator(issuer));
    }

    Issued issue(UserAccount user) {
        return issue(user, null);
    }

    Issued issue(UserAccount user, @Nullable UUID billerId) {
        Instant now = clock.instant();
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(user.id().toString())
                .claim("role", user.role().name())
                .jwtID(Ids.newId().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ttl)));
        if (billerId != null) {
            builder.claim("biller_id", billerId.toString());
        }
        JWTClaimsSet claims = builder.build();
        JWSHeader header = new JWSHeader.Builder(Ed25519Jws.ALGORITHM)
                .type(JOSEObjectType.JWT)
                .keyID(keys.keyId())
                .build();
        try {
            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(signer);
            return new Issued(jwt.serialize(), ttl);
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign access token", e);
        }
    }

    @Override
    public Jwt decode(String token) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (ParseException e) {
            throw new BadJwtException("Malformed token");
        }
        if (!Ed25519Jws.ALGORITHM.equals(jwt.getHeader().getAlgorithm())
                || !keys.keyId().equals(jwt.getHeader().getKeyID())) {
            throw new BadJwtException("Unknown signing algorithm or key");
        }
        try {
            if (!jwt.verify(verifier)) {
                throw new BadJwtException("Invalid signature");
            }
            Map<String, Object> claims = claimConverter.convert(jwt.getJWTClaimsSet().getClaims());
            Jwt decoded = Jwt.withTokenValue(token)
                    .headers(headers -> headers.putAll(jwt.getHeader().toJSONObject()))
                    .claims(values -> values.putAll(claims))
                    .build();

            OAuth2TokenValidatorResult result = validator.validate(decoded);
            if (result.hasErrors()) {
                throw new JwtValidationException("Token is expired or not ours", result.getErrors());
            }
            return decoded;
        } catch (JOSEException | ParseException e) {
            throw new BadJwtException("Invalid token");
        }
    }
}
