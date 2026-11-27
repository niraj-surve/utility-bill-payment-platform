package com.billpay.notifications.internal;

import com.billpay.identity.UserDirectory;
import com.billpay.scheduler.JobHandler;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends one email. The address is looked up from identity at this moment and never stored with the
 * message (NFR-9). A mail server hiccup is retried with backoff; after 5 attempts the email is
 * marked FAILED (the in-app copy was already delivered).
 */
@Component
class EmailSendHandler implements JobHandler {

    private record Pending(UUID userId, String title, String body, String link, String status) {
    }

    private final JdbcClient jdbc;
    private final UserDirectory users;
    private final JavaMailSender mail;
    private final String from;
    private final String portalUrl;

    EmailSendHandler(JdbcClient jdbc, UserDirectory users, JavaMailSender mail,
            @Value("${billpay.notifications.from}") String from, @Value("${billpay.notifications.portal-url}") String portalUrl) {
        this.jdbc = jdbc;
        this.users = users;
        this.mail = mail;
        this.from = from;
        this.portalUrl = portalUrl;
    }

    @Override
    public String type() {
        return NotificationService.EMAIL_SEND;
    }

    @Override
    public Result handle(Job job) {
        UUID id = UUID.fromString(job.payload().get("notification_id"));
        Pending pending = jdbc.sql("SELECT user_id, title, body, link, status FROM notifications.notification WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Pending(rs.getObject("user_id", UUID.class), rs.getString("title"), rs.getString("body"),
                        rs.getString("link"), rs.getString("status")))
                .single();
        if (!"PENDING".equals(pending.status())) {
            return new Done();
        }
        var contact = users.contact(pending.userId()).filter(UserDirectory.Contact::active).orElse(null);
        if (contact == null) {
            mark(id, "FAILED");
            return new Done();
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(contact.email());
            message.setSubject(pending.title());
            message.setText(pending.body() + (pending.link() == null ? "" : "\n\nOpen BillPay: " + portalUrl + pending.link())
                    + "\n\nThis is a simulation: no real money moves.");
            mail.send(message);
            mark(id, "SENT");
            return new Done();
        } catch (RuntimeException e) {
            if (job.isLastAttempt()) {
                mark(id, "FAILED");
                return new Done();
            }
            return new RetryLater("Mail server: " + e.getMessage());
        }
    }

    private void mark(UUID id, String status) {
        jdbc.sql("UPDATE notifications.notification SET status = :s, sent_at = CASE WHEN :s = 'SENT' THEN now() END WHERE id = :id")
                .param("s", status).param("id", id).update();
    }
}
