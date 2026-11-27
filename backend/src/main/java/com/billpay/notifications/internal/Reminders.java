package com.billpay.notifications.internal;

import com.billpay.billers.BillerService;
import com.billpay.billing.PayableBills;
import com.billpay.scheduler.JobHandler;
import com.billpay.scheduler.Jobs;
import com.billpay.shared.Ids;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bill reminders (phase 4): planned when a bill is fetched, three per bill (3 days before, on the
 * due date, the day after if still unpaid), never inside quiet hours, and cancelled when the bill is
 * paid. At send time the bill and the preferences are checked again, so a paid bill never gets one.
 */
@Component
class Reminders implements JobHandler {

    static final String REMINDER_SEND = "REMINDER_SEND";

    enum Kind {
        DUE_IN_3_DAYS(-3, LocalTime.of(10, 0)),
        DUE_TODAY(0, LocalTime.of(9, 0)),
        OVERDUE(1, LocalTime.of(10, 0));

        final int daysFromDue;
        final LocalTime at;

        Kind(int daysFromDue, LocalTime at) {
            this.daysFromDue = daysFromDue;
            this.at = at;
        }
    }

    private record Planned(UUID id, UUID billId, UUID userId, Kind kind, Instant sendAt, String status) {
    }

    private final JdbcClient jdbc;
    private final Jobs jobs;
    private final Preferences preferences;
    private final PayableBills bills;
    private final BillerService billers;
    private final NotificationService notifications;
    private final TransactionTemplate transaction;
    private final Clock clock;

    Reminders(JdbcClient jdbc, Jobs jobs, Preferences preferences, PayableBills bills, BillerService billers,
            NotificationService notifications, TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.preferences = preferences;
        this.bills = bills;
        this.billers = billers;
        this.notifications = notifications;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** From BillFetched: plan the reminders still ahead of us. Runs in the consumer's transaction. */
    void plan(UUID billId, UUID userId, LocalDate dueDate, String status) {
        if ("PAID".equals(status)) {
            cancel(billId);
            return;
        }
        Preferences.Preference prefs = preferences.of(userId);
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(prefs.timeZone()));
        for (Kind kind : Kind.values()) {
            LocalDate day = dueDate.plusDays(kind.daysFromDue);
            Instant target = day.atTime(kind.at).atZone(prefs.timeZone()).toInstant();
            if (target.isBefore(now)) {
                if (!day.equals(today)) {
                    continue;   // that moment has passed: no late "due in 3 days"
                }
                target = now;   // the right day, a bit late: send as soon as allowed
            }
            Instant sendAt = QuietHours.adjust(target, prefs.quietStart(), prefs.quietEnd(), prefs.timeZone());
            UUID id = jdbc.sql("""
                    INSERT INTO notifications.reminder (id, bill_id, user_id, kind, send_at) VALUES (:id, :bill, :user, :kind, :at)
                    ON CONFLICT (bill_id, kind) DO UPDATE SET send_at = EXCLUDED.send_at, updated_at = now()
                        WHERE notifications.reminder.status = 'PENDING'
                    RETURNING id
                    """)
                    .param("id", Ids.newId()).param("bill", billId).param("user", userId).param("kind", kind.name())
                    .param("at", sendAt.atOffset(ZoneOffset.UTC))
                    .query(UUID.class).optional().orElse(null);
            if (id != null) {
                jobs.schedule(REMINDER_SEND, "reminder:" + id, Map.of("reminder_id", id.toString()), sendAt, 3);
            }
        }
    }

    /** From BillPaid: nothing left to remind about. */
    void cancel(UUID billId) {
        jdbc.sql("UPDATE notifications.reminder SET status = 'SKIPPED', updated_at = now() WHERE bill_id = :b AND status = 'PENDING'")
                .param("b", billId).update();
    }

    @Override
    public String type() {
        return REMINDER_SEND;
    }

    @Override
    public Result handle(Job job) {
        UUID id = UUID.fromString(job.payload().get("reminder_id"));
        Planned r = jdbc.sql("SELECT id, bill_id, user_id, kind, send_at, status FROM notifications.reminder WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Planned(rs.getObject("id", UUID.class), rs.getObject("bill_id", UUID.class),
                        rs.getObject("user_id", UUID.class), Kind.valueOf(rs.getString("kind")),
                        rs.getObject("send_at", OffsetDateTime.class).toInstant(), rs.getString("status")))
                .single();
        if (!"PENDING".equals(r.status())) {
            return new Done();
        }
        Instant now = clock.instant();
        if (r.sendAt().isAfter(now.plus(Duration.ofMinutes(1)))) {
            return new RetryAt(r.sendAt(), "Due date moved; waiting");   // the bill was re-fetched with a new date
        }
        Preferences.Preference prefs = preferences.of(r.userId());
        Instant allowed = QuietHours.adjust(now, prefs.quietStart(), prefs.quietEnd(), prefs.timeZone());
        if (allowed.isAfter(now)) {
            return new RetryAt(allowed, "Quiet hours");
        }
        PayableBills.PayableBill bill = bills.findById(r.billId()).orElse(null);
        boolean skip = bill == null || bill.status() == PayableBills.PayableBill.Status.PAID || !prefs.remindersEnabled();
        transaction.executeWithoutResult(status -> {
            if (!skip) {
                notifications.notify(r.userId(), "REMINDER_" + r.kind().name(), Map.of(
                        "bill_id", bill.id().toString(), "biller_name", billers.name(bill.billerId()),
                        "amount", bill.amount().toPlainString(), "due_date", bill.dueDate().toString()), "reminder:" + r.id());
            }
            jdbc.sql("UPDATE notifications.reminder SET status = :s, updated_at = now() WHERE id = :id")
                    .param("s", skip ? "SKIPPED" : "SENT").param("id", r.id()).update();
        });
        return new Done();
    }
}
