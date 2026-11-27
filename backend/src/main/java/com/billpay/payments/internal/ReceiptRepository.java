package com.billpay.payments.internal;

import com.billpay.shared.Ids;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payments.receipt. */
@Repository
class ReceiptRepository {

    record Receipt(UUID paymentId, String receiptNumber, String billerReceipt, Instant issuedAt) {
    }

    private final JdbcClient jdbc;

    ReceiptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Idempotent: issuing the receipt twice for one payment keeps the first. */
    void insertIfAbsent(UUID paymentId, String receiptNumber, String billerReceipt, Instant issuedAt) {
        jdbc.sql("""
                INSERT INTO payments.receipt (id, payment_id, receipt_number, biller_receipt, issued_at)
                VALUES (:id, :paymentId, :number, :billerReceipt, :at)
                ON CONFLICT (payment_id) DO NOTHING
                """)
                .param("id", Ids.newId()).param("paymentId", paymentId).param("number", receiptNumber)
                .param("billerReceipt", billerReceipt).param("at", PaymentRepository.utc(issuedAt))
                .update();
    }

    Optional<Receipt> findByPayment(UUID paymentId) {
        return jdbc.sql("SELECT payment_id, receipt_number, biller_receipt, issued_at FROM payments.receipt WHERE payment_id = :id")
                .param("id", paymentId)
                .query((rs, n) -> new Receipt(rs.getObject("payment_id", UUID.class), rs.getString("receipt_number"),
                        rs.getString("biller_receipt"), rs.getObject("issued_at", OffsetDateTime.class).toInstant()))
                .optional();
    }
}
