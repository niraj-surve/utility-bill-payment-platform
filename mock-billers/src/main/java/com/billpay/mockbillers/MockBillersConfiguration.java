package com.billpay.mockbillers;

import java.time.Clock;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan
class MockBillersConfiguration {

    /** The one source of "now", so bill dates can be pinned in tests. */
    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}
