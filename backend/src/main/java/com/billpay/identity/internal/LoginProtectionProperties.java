package com.billpay.identity.internal;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code billpay.security.login-protection} (Security Design: Lockout and rate
 * limits).
 *
 * @param maxFailuresPerAccount failed sign-ins that lock an account
 * @param failureWindow         the window those failures are counted in
 * @param lockDuration          how long a locked account stays locked
 * @param maxAttemptsPerIp      sign-in attempts allowed from one IP address per window
 * @param ipWindow              the window for the IP limit
 */
@ConfigurationProperties("billpay.security.login-protection")
record LoginProtectionProperties(
        @DefaultValue("5") int maxFailuresPerAccount,
        @DefaultValue("15m") Duration failureWindow,
        @DefaultValue("15m") Duration lockDuration,
        @DefaultValue("20") int maxAttemptsPerIp,
        @DefaultValue("15m") Duration ipWindow) {
}
