package com.billpay.mockbillers.electricity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code mock.electricity}.
 *
 * @param apiKey     the key callers must send as {@code X-Api-Key}
 * @param outageRate share of requests (0.0 to 1.0) that get a 503, to imitate a flaky biller
 */
@ConfigurationProperties("mock.electricity")
record ElectricityProperties(String apiKey, @DefaultValue("0.05") double outageRate) {
}
