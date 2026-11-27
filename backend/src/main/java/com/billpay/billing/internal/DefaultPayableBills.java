package com.billpay.billing.internal;

import com.billpay.billing.PayableBills;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class DefaultPayableBills implements PayableBills {

    private final JdbcClient jdbc;
    private final ConsumerNumbers consumerNumbers;
    private final BillingEvents events;

    DefaultPayableBills(JdbcClient jdbc, ConsumerNumbers consumerNumbers, BillingEvents events) {
        this.jdbc = jdbc;
        this.consumerNumbers = consumerNumbers;
        this.events = events;
    }

    @Override
    public Optional<PayableBill> findOwned(UUID userId, UUID billId) {
        return find(billId).filter(bill -> bill.userId().equals(userId));
    }

    @Override
    public Optional<PayableBill> findById(UUID billId) {
        return find(billId);
    }

    /** Runs inside the payment's completing transaction, so BillPaid commits with the payment. */
    @Override
    public void markPaid(UUID billId) {
        jdbc.sql("UPDATE billing.bill SET status = 'PAID', updated_at = now(), version = version + 1 WHERE id = :id")
                .param("id", billId).update();
        events.billPaid(billId);
    }

    private Optional<PayableBill> find(UUID billId) {
        return jdbc.sql("""
                SELECT b.id, a.user_id, a.biller_id, a.consumer_number_enc, b.bill_ref, b.amount, b.due_date,
                       b.status, b.payable
                FROM billing.bill b JOIN billing.biller_account a ON a.id = b.biller_account_id
                WHERE b.id = :id
                """)
                .param("id", billId)
                .query((rs, n) -> new PayableBill(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getObject("biller_id", UUID.class),
                        consumerNumbers.decrypt(rs.getString("consumer_number_enc")),
                        rs.getString("bill_ref"),
                        rs.getBigDecimal("amount"),
                        rs.getObject("due_date", LocalDate.class),
                        PayableBill.Status.valueOf(rs.getString("status")),
                        rs.getBoolean("payable")))
                .optional();
    }
}
