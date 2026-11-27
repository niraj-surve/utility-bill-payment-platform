package com.billpay.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;

class QuietHoursAndTemplatesTests {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    static final LocalTime NINE_PM = LocalTime.of(21, 0);
    static final LocalTime EIGHT_AM = LocalTime.of(8, 0);

    @Test
    void outsideQuietHoursNothingMoves() {
        Instant tenAm = Instant.parse("2026-12-04T04:30:00Z");   // 10:00 in India
        assertThat(QuietHours.adjust(tenAm, NINE_PM, EIGHT_AM, INDIA)).isEqualTo(tenAm);
    }

    @Test
    void lateEveningMovesToEightNextMorning() {
        Instant elevenPm = Instant.parse("2026-12-04T17:30:00Z");   // 23:00 in India
        assertThat(QuietHours.adjust(elevenPm, NINE_PM, EIGHT_AM, INDIA)).isEqualTo(Instant.parse("2026-12-05T02:30:00Z"));
    }

    @Test
    void earlyMorningMovesToEightTheSameMorning() {
        Instant sixAm = Instant.parse("2026-12-05T00:30:00Z");   // 06:00 in India
        assertThat(QuietHours.adjust(sixAm, NINE_PM, EIGHT_AM, INDIA)).isEqualTo(Instant.parse("2026-12-05T02:30:00Z"));
    }

    @Test
    void messagesUseIndianGroupingAndPlainWords() {
        Templates.Message m = Templates.render("PAYMENT_COMPLETED", Map.of("amount", "184500.00", "total", "186345.00",
                "fee", "1845.00", "biller_name", "Mock Electricity Board", "payment_id", "p1"));

        assertThat(m.title()).isEqualTo("Your bill is paid");
        assertThat(m.body()).contains("₹1,84,500.00").contains("₹1,86,345.00").doesNotContain("COMPLETED");
        assertThat(m.link()).isEqualTo("/payments/p1");
    }
}
