package com.billpay.identity.internal;

import com.billpay.audit.Audit;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.RateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Guards sign-in against password guessing (Security Design T2), with counters in Redis:
 * <ul>
 *   <li>at most 20 attempts per IP address per 15 minutes, then 429 RATE_LIMITED;</li>
 *   <li>5 failed sign-ins on one email within 15 minutes lock it for 15 minutes (423 ACCOUNT_LOCKED).</li>
 * </ul>
 * Emails that are not registered are counted and locked exactly like real ones, so the lockout
 * cannot be used to discover which emails have accounts. Redis keys hold a SHA-256 of the
 * email, never the email itself.
 */
@Component
class LoginProtection {

    private static final Logger log = LoggerFactory.getLogger(LoginProtection.class);

    private final RateLimiter rateLimiter;
    private final StringRedisTemplate redis;
    private final LoginProtectionProperties properties;
    private final Audit audit;
    private final TransactionTemplate transaction;

    LoginProtection(RateLimiter rateLimiter, StringRedisTemplate redis, LoginProtectionProperties properties,
            Audit audit, TransactionTemplate transaction) {
        this.rateLimiter = rateLimiter;
        this.redis = redis;
        this.properties = properties;
        this.audit = audit;
        this.transaction = transaction;
    }

    /** Step 1, before anything else: one IP address may not try too often. */
    void checkIpAddress(String ip) {
        RateLimiter.Result result = rateLimiter.hit("billpay:login:ip:" + ip,
                properties.maxAttemptsPerIp(), properties.ipWindow());
        if (!result.allowed()) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "Too many sign-in attempts. Try again later.",
                    List.of(), Map.of(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(result.retryAfter())));
        }
    }

    /** Step 2: a locked account is refused before its password is even checked. */
    void checkNotLocked(String email) {
        Duration remaining = lockRemaining(email);
        if (!remaining.isZero()) {
            throw locked(remaining);
        }
    }

    /** After a wrong password: count it, and lock the account when the limit is reached. */
    void recordFailure(String email) {
        String id = emailId(email);
        RateLimiter.Result failures = rateLimiter.hit("billpay:login:fail:" + id,
                properties.maxFailuresPerAccount(), properties.failureWindow());
        if (failures.count() >= properties.maxFailuresPerAccount()) {
            try {
                redis.opsForValue().set(lockKey(id), "1", properties.lockDuration());
                rateLimiter.reset("billpay:login:fail:" + id);
            } catch (DataAccessException redisDown) {
                log.warn("Could not store account lock: {}", redisDown.getMessage());
                return;
            }
            // Security Design: locks are audited (the email's fingerprint, never the email itself).
            log.warn("Account {} locked for {} after {} failed sign-ins", id, properties.lockDuration(), failures.count());
            transaction.executeWithoutResult(status -> audit.record(Audit.Actor.system("LOGIN_PROTECTION"), "ACCOUNT_LOCKED",
                    "LOGIN", id, Map.of("failures", failures.count(), "locked_for", properties.lockDuration().toString())));
            throw locked(properties.lockDuration());
        }
    }

    /** After a successful sign-in: earlier failures no longer count. */
    void recordSuccess(String email) {
        rateLimiter.reset("billpay:login:fail:" + emailId(email));
    }

    private Duration lockRemaining(String email) {
        try {
            Long millis = redis.getExpire(lockKey(emailId(email)), TimeUnit.MILLISECONDS);
            return millis != null && millis > 0 ? Duration.ofMillis(millis) : Duration.ZERO;
        } catch (DataAccessException redisDown) {
            log.warn("Could not read account lock, allowing sign-in: {}", redisDown.getMessage());
            return Duration.ZERO;
        }
    }

    private static ApiException locked(Duration remaining) {
        return new ApiException(ErrorCode.ACCOUNT_LOCKED,
                "Too many failed sign-ins. This account is locked for a while; try again later.",
                List.of(), Map.of(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(remaining)));
    }

    private static String lockKey(String emailId) {
        return "billpay:login:lock:" + emailId;
    }

    /** SHA-256 of the normalised email: a stable key that does not put personal data in Redis. */
    private static String emailId(String email) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(email.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
