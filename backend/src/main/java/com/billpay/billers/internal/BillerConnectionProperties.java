package com.billpay.billers.internal;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code billpay.billers}: how to reach each biller, and how patient to be.
 * Connection details differ per environment, so they live here and not in the biller table.
 *
 * @param connections per biller code: address, API key and read timeout
 * @param resilience  circuit breaker, time limit and bulkhead settings shared by all billers
 */
@ConfigurationProperties("billpay.billers")
record BillerConnectionProperties(Map<String, Connection> connections, @DefaultValue Resilience resilience) {

    /**
     * @param callbackSecret for billers that report results later by callback (broadband): the
     *                       HMAC secret their callbacks are signed with
     */
    record Connection(String baseUrl, String apiKey, @DefaultValue("2s") Duration readTimeout, String callbackSecret) {

        @ConstructorBinding
        Connection {
        }

        Connection(String baseUrl, String apiKey, Duration readTimeout) {
            this(baseUrl, apiKey, readTimeout, null);
        }
    }

    /**
     * @param timeLimit            the most a whole biller call may take
     * @param failureRatePercent   the breaker opens when this share of recent calls failed...
     * @param windowSize           ...counted over this many recent calls...
     * @param minimumCalls         ...once at least this many calls were made
     * @param openFor              how long the breaker stays open before testing the biller again
     * @param maxConcurrentCalls   bulkhead: calls in flight to one biller at once
     */
    record Resilience(
            @DefaultValue("3s") Duration timeLimit,
            @DefaultValue("50") float failureRatePercent,
            @DefaultValue("10") int windowSize,
            @DefaultValue("5") int minimumCalls,
            @DefaultValue("30s") Duration openFor,
            @DefaultValue("20") int maxConcurrentCalls) {
    }
}
