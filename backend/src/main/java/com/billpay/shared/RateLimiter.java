package com.billpay.shared;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Counts events per key in Redis using fixed time windows: the first hit starts a window of the
 * given length, and the counter disappears on its own when the window ends. Used for sign-in
 * protection now, and later for the bill-fetch and payment rate limits.
 * <p>
 * If Redis cannot be reached the request is allowed and a warning is logged ("fail open"), so
 * a Redis outage does not stop every customer from signing in.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    /**
     * Runs inside Redis as one step, so two requests arriving together cannot both see "first hit"
     * or skip setting the expiry. Returns the new count and the milliseconds left in the window.
     */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> HIT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return {count, redis.call('PTTL', KEYS[1])}
            """, List.class);

    /**
     * @param count      hits in the current window, including this one
     * @param retryAfter time until the window ends; how long to wait when not allowed
     */
    public record Result(boolean allowed, long count, Duration retryAfter) {
    }

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Records one hit and says whether it is within {@code limit} hits per {@code window}. */
    public Result hit(String key, int limit, Duration window) {
        try {
            List<?> reply = redis.execute(HIT, List.of(key), String.valueOf(window.toMillis()));
            long count = ((Number) reply.get(0)).longValue();
            long millisLeft = Math.max(((Number) reply.get(1)).longValue(), 0);
            return new Result(count <= limit, count, Duration.ofMillis(millisLeft));
        } catch (DataAccessException redisDown) {
            log.warn("Rate limiter unavailable, allowing request for {}: {}", key, redisDown.getMessage());
            return new Result(true, 0, Duration.ZERO);
        }
    }

    /** Forgets the counter, for example after a successful sign-in. */
    public void reset(String key) {
        try {
            redis.delete(key);
        } catch (DataAccessException redisDown) {
            log.warn("Rate limiter unavailable, could not reset {}: {}", key, redisDown.getMessage());
        }
    }

    /** Whole seconds for a Retry-After header, at least 1. */
    public static String retryAfterSeconds(Duration wait) {
        return String.valueOf(Math.max(1, (wait.toMillis() + 999) / 1000));
    }
}
