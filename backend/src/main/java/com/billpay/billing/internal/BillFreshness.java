package com.billpay.billing.internal;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * The 5-minute bill cache (FR-BF-2). The bills themselves always live in PostgreSQL; Redis only
 * remembers "this account was fetched from the biller recently", in a key that deletes itself
 * after 5 minutes. While the key exists, bills are served from the database without calling the
 * biller.
 * <p>
 * If Redis is unreachable every request counts as "not fresh", so the biller is simply asked
 * again: slower, but never wrong.
 */
@Component
class BillFreshness {

    static final Duration TTL = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(BillFreshness.class);

    private final StringRedisTemplate redis;

    BillFreshness(StringRedisTemplate redis) {
        this.redis = redis;
    }

    boolean isFresh(UUID billerAccountId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(billerAccountId)));
        } catch (DataAccessException redisDown) {
            log.warn("Bill cache unavailable, asking the biller: {}", redisDown.getMessage());
            return false;
        }
    }

    void markFetched(UUID billerAccountId) {
        try {
            redis.opsForValue().set(key(billerAccountId), "1", TTL);
        } catch (DataAccessException redisDown) {
            log.warn("Bill cache unavailable, not caching: {}", redisDown.getMessage());
        }
    }

    private static String key(UUID billerAccountId) {
        return "billpay:bills:fresh:" + billerAccountId;
    }
}
