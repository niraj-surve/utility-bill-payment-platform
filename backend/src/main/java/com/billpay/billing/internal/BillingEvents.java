package com.billpay.billing.internal;

import com.billpay.shared.Outbox;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Writes billing.events (BillFetched, BillPaid) to the outbox, inside the transaction that saved the
 * change. The notifications module plans and cancels reminders from them.
 */
@Component
class BillingEvents {

    private final Outbox outbox;
    private final JdbcClient jdbc;

    BillingEvents(Outbox outbox, JdbcClient jdbc) {
        this.outbox = outbox;
        this.jdbc = jdbc;
    }

    void billFetched(UUID billId) {
        outbox.append(Outbox.BILLING_EVENTS, billId, "BillFetched", describe(billId));
    }

    void billPaid(UUID billId) {
        outbox.append(Outbox.BILLING_EVENTS, billId, "BillPaid", describe(billId));
    }

    private Map<String, Object> describe(UUID billId) {
        return jdbc.sql("""
                SELECT b.id, a.user_id, a.biller_id, a.nickname, b.bill_ref, b.amount, b.due_date, b.status
                FROM billing.bill b JOIN billing.biller_account a ON a.id = b.biller_account_id WHERE b.id = :id
                """)
                .param("id", billId)
                .query((rs, n) -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("bill_id", rs.getString("id"));
                    payload.put("user_id", rs.getString("user_id"));
                    payload.put("biller_id", rs.getString("biller_id"));
                    payload.put("account_nickname", rs.getString("nickname"));
                    payload.put("bill_ref", rs.getString("bill_ref"));
                    payload.put("amount", rs.getBigDecimal("amount").toPlainString());
                    payload.put("due_date", rs.getString("due_date"));
                    payload.put("status", rs.getString("status"));
                    return payload;
                })
                .single();
    }
}
