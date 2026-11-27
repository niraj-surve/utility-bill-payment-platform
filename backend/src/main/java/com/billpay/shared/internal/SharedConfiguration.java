package com.billpay.shared.internal;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SharedConfiguration {

    /**
     * The one source of "now". Code asks this clock instead of calling Instant.now() directly,
     * so tests can move time forward (token expiry, lockouts, due dates) without waiting.
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
