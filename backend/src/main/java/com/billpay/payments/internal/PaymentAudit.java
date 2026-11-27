package com.billpay.payments.internal;

import com.billpay.audit.Audit;
import com.billpay.payments.PaymentStateChanged;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Every payment state change goes into the audit trail, in the same transaction (FR-OP-7). */
@Component
class PaymentAudit {

    private final Audit audit;

    PaymentAudit(Audit audit) {
        this.audit = audit;
    }

    @EventListener
    public void on(PaymentStateChanged change) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", change.from() == null ? null : change.from().name());
        detail.put("after", change.to().name());
        detail.put("reason", change.reason());
        boolean person = change.actor() != null && change.actor().length() == 36;   // a user id
        audit.record(new Audit.Actor(change.actor() == null ? "SYSTEM" : change.actor(), person ? "USER" : "SYSTEM", null),
                "PAYMENT_STATE_CHANGED", "PAYMENT", change.paymentId().toString(), detail);
    }
}
