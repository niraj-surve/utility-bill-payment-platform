package com.billpay.shared.internal;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on @Async (work after a response, on virtual threads since spring.threads.virtual is on)
 * and @Scheduled (small periodic sweepers). The database-backed job runner (phase 4) takes over
 * retries and timed work that must survive restarts.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableScheduling
class AsyncConfiguration {
}
