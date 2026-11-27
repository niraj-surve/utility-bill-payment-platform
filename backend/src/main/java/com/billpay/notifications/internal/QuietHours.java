package com.billpay.notifications.internal;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Reminders never arrive in the customer's quiet hours (default 21:00 to 08:00, their time zone). */
final class QuietHours {

    private QuietHours() {
    }

    /** {@code at}, or the end of the quiet period if {@code at} falls inside it. */
    static Instant adjust(Instant at, LocalTime start, LocalTime end, ZoneId zone) {
        ZonedDateTime local = at.atZone(zone);
        LocalTime time = local.toLocalTime();
        boolean wraps = start.isAfter(end);   // 21:00 to 08:00 spans midnight
        boolean quiet = wraps ? (!time.isBefore(start) || time.isBefore(end)) : (!time.isBefore(start) && time.isBefore(end));
        if (!quiet) {
            return at;
        }
        ZonedDateTime endToday = local.with(end).withSecond(0).withNano(0);
        return (endToday.isAfter(local) ? endToday : endToday.plusDays(1)).toInstant();
    }
}
