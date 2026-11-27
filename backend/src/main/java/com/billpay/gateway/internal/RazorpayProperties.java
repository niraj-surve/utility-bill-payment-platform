package com.billpay.gateway.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code billpay.gateway.razorpay}, from the environment (.env locally). Test-mode
 * keys only in v1 (Security Design). With no key id set, the local simulator is used instead.
 *
 * @param keyId         public key id, also given to the browser checkout (rzp_test_...)
 * @param keySecret     secret for API calls and checkout signatures; never leaves the server
 * @param webhookSecret secret Razorpay signs webhooks with
 * @param baseUrl       Razorpay's API
 */
@ConfigurationProperties("billpay.gateway.razorpay")
record RazorpayProperties(
        String keyId,
        String keySecret,
        String webhookSecret,
        @DefaultValue("https://api.razorpay.com/v1") String baseUrl) {

    boolean configured() {
        return keyId != null && !keyId.isBlank();
    }
}
