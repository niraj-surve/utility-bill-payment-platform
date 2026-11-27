package com.billpay.notifications.internal;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** notification_preference, with the defaults for customers who never changed anything. */
@Repository
class Preferences {

    record Preference(boolean remindersEnabled, LocalTime quietStart, LocalTime quietEnd, ZoneId timeZone) {

        static Preference defaults() {
            return new Preference(true, LocalTime.of(21, 0), LocalTime.of(8, 0), ZoneId.of("Asia/Kolkata"));
        }
    }

    private final JdbcClient jdbc;

    Preferences(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Preference of(UUID userId) {
        return jdbc.sql("SELECT reminders_enabled, quiet_start, quiet_end, time_zone FROM notifications.notification_preference WHERE user_id = :u")
                .param("u", userId)
                .query((rs, n) -> new Preference(rs.getBoolean("reminders_enabled"), rs.getObject("quiet_start", LocalTime.class),
                        rs.getObject("quiet_end", LocalTime.class), ZoneId.of(rs.getString("time_zone"))))
                .optional().orElse(Preference.defaults());
    }

    void save(UUID userId, Preference p) {
        jdbc.sql("""
                INSERT INTO notifications.notification_preference (user_id, reminders_enabled, quiet_start, quiet_end, time_zone)
                VALUES (:u, :enabled, :start, :end, :zone)
                ON CONFLICT (user_id) DO UPDATE SET reminders_enabled = EXCLUDED.reminders_enabled,
                    quiet_start = EXCLUDED.quiet_start, quiet_end = EXCLUDED.quiet_end, time_zone = EXCLUDED.time_zone,
                    updated_at = now()
                """)
                .param("u", userId).param("enabled", p.remindersEnabled()).param("start", p.quietStart())
                .param("end", p.quietEnd()).param("zone", p.timeZone().getId())
                .update();
    }
}
