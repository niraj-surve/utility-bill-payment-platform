package com.billpay.notifications.internal;

import com.billpay.scheduler.Jobs;
import com.billpay.shared.Ids;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends one message on two channels: the in-app inbox (immediately) and email (by a retrying job).
 * The dedupe key (the event or reminder) means a repeated event never sends a message twice.
 */
@Service
class NotificationService {

    static final String EMAIL_SEND = "NOTIFICATION_EMAIL";

    private final JdbcClient jdbc;
    private final Jobs jobs;
    private final Clock clock;

    NotificationService(JdbcClient jdbc, Jobs jobs, Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void notify(UUID userId, String template, Map<String, String> values, String dedupeKey) {
        Templates.Message message = Templates.render(template, values);
        insert(userId, "IN_APP", template, message, dedupeKey, "SENT");
        insert(userId, "EMAIL", template, message, dedupeKey, "PENDING").ifPresent(emailId ->
                jobs.schedule(EMAIL_SEND, "email:" + emailId, Map.of("notification_id", emailId.toString()), clock.instant(), 5));
    }

    private Optional<UUID> insert(UUID userId, String channel, String template, Templates.Message m, String dedupeKey, String status) {
        UUID id = Ids.newId();
        int inserted = jdbc.sql("""
                INSERT INTO notifications.notification (id, user_id, channel, template, title, body, status, dedupe_key, link, sent_at)
                VALUES (:id, :u, :channel, :template, :title, :body, :status, :key, :link, :sentAt)
                ON CONFLICT (user_id, channel, dedupe_key) DO NOTHING
                """)
                .param("id", id).param("u", userId).param("channel", channel).param("template", template)
                .param("title", m.title()).param("body", m.body()).param("status", status).param("key", dedupeKey)
                .param("link", m.link()).param("sentAt", "SENT".equals(status) ? clock.instant().atOffset(ZoneOffset.UTC) : null)
                .update();
        return inserted == 1 ? Optional.of(id) : Optional.empty();
    }
}
