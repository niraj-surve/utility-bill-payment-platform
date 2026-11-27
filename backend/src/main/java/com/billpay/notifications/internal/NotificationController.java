package com.billpay.notifications.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The customer's in-app inbox and reminder settings. */
@RestController
@PreAuthorize("hasRole('CUSTOMER')")
class NotificationController {

    record Item(UUID id, String title, String body, String link, Instant createdAt, boolean read) {
    }

    record Inbox(List<Item> items, @Nullable String nextCursor, long unreadCount) {
    }

    /** Times as "21:00"; time zone as an IANA name such as "Asia/Kolkata". */
    record PreferenceView(boolean remindersEnabled, String quietStart, String quietEnd, String timeZone) {
    }

    private final JdbcClient jdbc;
    private final Preferences preferences;

    NotificationController(JdbcClient jdbc, Preferences preferences) {
        this.jdbc = jdbc;
        this.preferences = preferences;
    }

    @GetMapping("/api/v1/notifications")
    Inbox inbox(@AuthenticationPrincipal Jwt caller, @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) @Nullable String cursor) {
        UUID user = userId(caller);
        int size = Math.clamp(limit, 1, 100);
        Instant cursorAt = null;
        UUID cursorId = null;
        if (cursor != null) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
                cursorAt = Instant.parse(parts[0]);
                cursorId = UUID.fromString(parts[1]);
            } catch (RuntimeException e) {
                throw ApiException.invalidField("cursor", "Invalid cursor.");
            }
        }
        List<Item> page = jdbc.sql("""
                SELECT id, title, body, link, created_at, read_at IS NOT NULL AS read FROM notifications.notification
                WHERE user_id = :u AND channel = 'IN_APP'
                  AND (CAST(:at AS timestamptz) IS NULL OR (created_at, id) < (:at, :id))
                ORDER BY created_at DESC, id DESC LIMIT :limit
                """)
                .param("u", user).param("at", cursorAt == null ? null : cursorAt.atOffset(ZoneOffset.UTC))
                .param("id", cursorId).param("limit", size + 1)
                .query((rs, n) -> new Item(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("body"),
                        rs.getString("link"), rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getBoolean("read")))
                .list();
        String next = null;
        if (page.size() > size) {
            page = page.subList(0, size);
            Item last = page.getLast();
            next = Base64.getUrlEncoder().withoutPadding().encodeToString((last.createdAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        long unread = jdbc.sql("SELECT count(*) FROM notifications.notification WHERE user_id = :u AND channel = 'IN_APP' AND read_at IS NULL")
                .param("u", user).query(Long.class).single();
        return new Inbox(page, next, unread);
    }

    @PostMapping("/api/v1/notifications/{id}/read")
    ResponseEntity<Void> markRead(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        int updated = jdbc.sql("""
                UPDATE notifications.notification SET read_at = COALESCE(read_at, now())
                WHERE id = :id AND user_id = :u AND channel = 'IN_APP'
                """).param("id", id).param("u", userId(caller)).update();
        if (updated == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "No such notification.");
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/notification-preferences")
    PreferenceView getPreferences(@AuthenticationPrincipal Jwt caller) {
        return view(preferences.of(userId(caller)));
    }

    @PutMapping("/api/v1/notification-preferences")
    PreferenceView putPreferences(@AuthenticationPrincipal Jwt caller, @RequestBody PreferenceView request) {
        LocalTime start = time("quiet_start", request.quietStart());
        LocalTime end = time("quiet_end", request.quietEnd());
        ZoneId zone;
        try {
            zone = ZoneId.of(request.timeZone());
        } catch (DateTimeException | NullPointerException e) {
            throw ApiException.invalidField("time_zone", "Use a time zone name such as Asia/Kolkata.");
        }
        Preferences.Preference saved = new Preferences.Preference(request.remindersEnabled(), start, end, zone);
        preferences.save(userId(caller), saved);
        return view(saved);
    }

    private static LocalTime time(String field, String value) {
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw ApiException.invalidField(field, "Use 24-hour time like 21:00.");
        }
    }

    private static PreferenceView view(Preferences.Preference p) {
        return new PreferenceView(p.remindersEnabled(), p.quietStart().toString(), p.quietEnd().toString(), p.timeZone().getId());
    }

    private static UUID userId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }
}
