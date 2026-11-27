package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rotating refresh tokens (FR-ID-2, Security Design T3). A refresh token is a random 256-bit
 * value that lives 7 days and works once: each use returns a new token in the same family. If a
 * token that was already used comes back, someone has a copy of it, so the whole family is
 * revoked and the user must sign in again.
 */
@Service
class RefreshTokens {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokens.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    record Rotated(UserAccount user, String refreshToken) {
    }

    private final RefreshTokenRepository tokens;
    private final UserRepository users;
    private final RefreshTokenProperties properties;
    private final Clock clock;

    RefreshTokens(RefreshTokenRepository tokens, UserRepository users, RefreshTokenProperties properties, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
    }

    /** At sign-in: a new family with its first token. */
    @Transactional
    String startFamily(UserAccount user) {
        return issue(user.id(), Ids.newId(), clock.instant());
    }

    /**
     * Swaps a refresh token for a new one. {@code noRollbackFor}: when reuse is detected we revoke
     * the family and then refuse the request; the revocation must be saved even though the request
     * fails.
     */
    @Transactional(noRollbackFor = ApiException.class)
    Rotated rotate(String presentedToken) {
        Instant now = clock.instant();
        RefreshTokenRepository.StoredToken stored = tokens.findByHashForUpdate(hash(presentedToken))
                .orElseThrow(RefreshTokens::rejected);

        if (stored.revokedAt() != null) {
            throw rejected();
        }
        if (stored.usedAt() != null) {
            log.warn("Refresh token reuse detected; revoking token family {} of user {}",
                    stored.familyId(), stored.userId());
            tokens.revokeFamily(stored.familyId(), now);
            throw rejected();
        }
        if (!stored.expiresAt().isAfter(now)) {
            throw rejected();
        }
        UserAccount user = users.findById(stored.userId())
                .filter(found -> found.status() == UserAccount.Status.ACTIVE)
                .orElse(null);
        if (user == null) {
            tokens.revokeFamily(stored.familyId(), now);
            throw rejected();
        }

        tokens.markUsed(stored.id(), now);
        return new Rotated(user, issue(user.id(), stored.familyId(), now));
    }

    /** At logout: revokes the family the token belongs to, if it belongs to this user. */
    @Transactional
    void revokeFamily(String presentedToken, UUID userId) {
        tokens.findByHashForUpdate(hash(presentedToken))
                .filter(stored -> stored.userId().equals(userId))
                .ifPresent(stored -> tokens.revokeFamily(stored.familyId(), clock.instant()));
    }

    private String issue(UUID userId, UUID familyId, Instant now) {
        byte[] bytes = new byte[32];   // 256 random bits: cannot be guessed
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.insert(Ids.newId(), userId, familyId, hash(token), now.plus(properties.ttl()));
        return token;
    }

    /**
     * SHA-256 is enough here (unlike passwords): the token is already 256 random bits, so there
     * is nothing to guess. A stolen database copy still cannot be used to sign in.
     */
    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ApiException rejected() {
        return new ApiException(ErrorCode.UNAUTHENTICATED, "Your session has ended. Sign in again.");
    }
}
