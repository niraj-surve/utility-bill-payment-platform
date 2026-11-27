package com.billpay.gateway.internal;

import com.billpay.gateway.GatewayClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RazorpayProperties.class)
class GatewayConfiguration {

    private static final Logger log = LoggerFactory.getLogger(GatewayConfiguration.class);

    /** Razorpay test mode when a key id is configured; otherwise the local simulator. */
    @Bean
    GatewayClient gatewayClient(RazorpayProperties properties) {
        if (properties.configured()) {
            if (!properties.keyId().startsWith("rzp_test_")) {
                throw new IllegalStateException("Only Razorpay test-mode keys (rzp_test_...) are allowed in v1.");
            }
            log.info("Payment gateway: Razorpay test mode");
            return new RazorpayGatewayClient(properties);
        }
        log.warn("Payment gateway: SIMULATED (no RAZORPAY_KEY_ID set). Payments are paid with the dev endpoint.");
        return new SimulatedGatewayClient();
    }
}
