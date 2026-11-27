package com.billpay.payments.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The 1% convenience fee, rounded half-up to the paisa. */
class FeeTests {

    @ParameterizedTest
    @CsvSource({
            "1845.00, 18.45",
            "1.00, 0.01",
            "1.04, 0.01",      // 0.0104 rounds down
            "1.50, 0.02",      // 0.015 is exactly half: rounds up
            "642.50, 6.43",    // 6.425: half rounds up
            "50000.00, 500.00",
    })
    void feeIsOnePercentRoundedHalfUp(String amount, String expectedFee) {
        assertThat(PaymentRules.feeFor(new BigDecimal(amount))).isEqualTo(new BigDecimal(expectedFee));
    }
}
