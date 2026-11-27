package com.billpay.billing.internal;

import com.billpay.billers.FetchedBill;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for billing.bill. */
@Repository
class BillRepository {

    record Bill(UUID id, UUID billerAccountId, String billRef, BigDecimal amount, String currency,
            LocalDate billDate, LocalDate dueDate, String status, boolean payable, Instant fetchedAt) {
    }

    private final JdbcClient jdbc;

    BillRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Saves a fetched bill and returns its id. The same bill fetched again (same biller_account_id
     * and bill_ref) updates the existing row instead of adding a duplicate: "upsert" with ON CONFLICT.
     */
    UUID upsert(UUID billerAccountId, FetchedBill bill, Instant fetchedAt) {
        return jdbc.sql("""
                INSERT INTO billing.bill (id, biller_account_id, bill_ref, amount, bill_date, due_date,
                                          status, payable, raw_response, fetched_at)
                VALUES (:id, :accountId, :billRef, :amount, :billDate, :dueDate,
                        :status, :payable, :raw, :fetchedAt)
                ON CONFLICT (biller_account_id, bill_ref) DO UPDATE SET
                    amount = EXCLUDED.amount, bill_date = EXCLUDED.bill_date, due_date = EXCLUDED.due_date,
                    status = EXCLUDED.status, payable = EXCLUDED.payable, raw_response = EXCLUDED.raw_response,
                    fetched_at = EXCLUDED.fetched_at, updated_at = now(), version = billing.bill.version + 1
                RETURNING id
                """)
                .param("id", Ids.newId())
                .param("accountId", billerAccountId)
                .param("billRef", bill.billRef())
                .param("amount", bill.amount())
                .param("billDate", bill.billDate())
                .param("dueDate", bill.dueDate())
                .param("status", bill.status().name())
                .param("payable", bill.payable())
                .param("raw", bill.rawResponse())
                .param("fetchedAt", fetchedAt.atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .single();
    }

    /** An account's bills, latest due date first. */
    List<Bill> findByAccount(UUID billerAccountId) {
        return jdbc.sql("""
                SELECT id, biller_account_id, bill_ref, amount, currency, bill_date, due_date, status, payable, fetched_at
                FROM billing.bill WHERE biller_account_id = :accountId ORDER BY due_date DESC
                """)
                .param("accountId", billerAccountId)
                .query(BillRepository::map)
                .list();
    }

    private static Bill map(ResultSet rs, int rowNum) throws SQLException {
        return new Bill(
                rs.getObject("id", UUID.class),
                rs.getObject("biller_account_id", UUID.class),
                rs.getString("bill_ref"),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                rs.getObject("bill_date", LocalDate.class),
                rs.getObject("due_date", LocalDate.class),
                rs.getString("status"),
                rs.getBoolean("payable"),
                rs.getObject("fetched_at", OffsetDateTime.class).toInstant());
    }
}
