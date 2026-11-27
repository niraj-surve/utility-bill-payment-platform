package com.billpay.mockbillers.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Failure injection (FR-MB-2): each biller can be switched into a misbehaving mode for a while, so
 * the platform's timeouts, circuit breaker, status checks and refunds can be shown working.
 */
@Component
public class Behaviours {

    public enum Mode {
        /** Normal service. */
        NORMAL,
        /** Answer far too late and do nothing: the caller times out, nothing was processed. */
        TIMEOUT,
        /** Take the payment, then answer far too late: the caller times out although it was paid. */
        TIMEOUT_AFTER_ACCEPT,
        /** Refuse every payment. */
        REJECT,
        /** 503 for everything: a downtime window. */
        DOWN,
        /** A repeated reference gets "duplicate" instead of the original receipt. */
        DUPLICATE_REFERENCE
    }

    public record Behaviour(Mode mode, Instant until) {
    }

    private final Map<String, Behaviour> byBiller = new ConcurrentHashMap<>();
    private final Clock clock;

    public Behaviours(Clock clock) {
        this.clock = clock;
    }

    public void set(String biller, Mode mode, Duration duration) {
        byBiller.put(biller, new Behaviour(mode, clock.instant().plus(duration)));
    }

    public void reset(String biller) {
        byBiller.remove(biller);
    }

    /** The current mode, back to NORMAL once the window has passed. */
    public Mode current(String biller) {
        Behaviour behaviour = byBiller.get(biller);
        if (behaviour == null || clock.instant().isAfter(behaviour.until())) {
            return Mode.NORMAL;
        }
        return behaviour.mode();
    }

    public Map<String, Behaviour> all() {
        return Map.copyOf(byBiller);
    }

    /** Long enough to exceed any caller's time limit. */
    public static void stall() {
        try {
            Thread.sleep(Duration.ofSeconds(8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
