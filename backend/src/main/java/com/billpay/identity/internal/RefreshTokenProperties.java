package com.billpay.identity.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code billpay.security.refresh-token}.
 *
 * @param ttl          how long a refresh token lives (Security Design: 7 days)
 * @param cookieName   the cookie that carries it to browsers
 * @param cookieSecure send the cookie over HTTPS only; browsers also accept it on http://localhost
 */
@ConfigurationProperties("billpay.security.refresh-token")
record RefreshTokenProperties(
        @DefaultValue("7d") Duration ttl,
        @DefaultValue("billpay_refresh") String cookieName,
        @DefaultValue("true") boolean cookieSecure) {
}
