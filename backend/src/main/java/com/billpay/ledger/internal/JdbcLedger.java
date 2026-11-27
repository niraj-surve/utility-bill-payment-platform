package com.billpay.ledger.internal;

import com.billpay.ledger.Ledger;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Hand-written SQL for the ledger tables. Balance and insert-only rules are also enforced by triggers. */
@Service
class JdbcLedger implements Ledger {

    private final JdbcClient jdbc;

    JdbcLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** MANDATORY: a posting only ever happens inside the caller's transaction, never on its own. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean post(UUID paymentId, Kind kind, String memo, List<Leg> legs) {
        BigDecimal debits = sum(legs, Side.DEBIT);
        BigDecimal credits = sum(legs, Side.CREDIT);
        if (legs.size() < 2 || debits.compareTo(credits) != 0 || debits.signum() <= 0) {
            throw new IllegalArgumentException("Unbalanced ledger posting for " + paymentId + ": " + debits + " vs " + credits);
        }
        UUID transactionId = Ids.newId();
        int inserted = jdbc.sql("""
                INSERT INTO ledger.ledger_transaction (id, payment_id, kind, memo) VALUES (:id, :paymentId, :kind, :memo)
                ON CONFLICT (payment_id, kind) DO NOTHING
                """)
                .param("id", transactionId).param("paymentId", paymentId).param("kind", kind.name()).param("memo", memo)
                .update();
        if (inserted == 0) {
            return false;   // already posted: a repeat of work that was done
        }
        for (Leg leg : legs) {
            jdbc.sql("""
                    INSERT INTO ledger.ledger_entry (transaction_id, account_id, amount, side)
                    SELECT :tx, id, :amount, :side FROM ledger.ledger_account WHERE code = :account
                    """)
                    .param("tx", transactionId).param("amount", leg.amount()).param("side", leg.side().name())
                    .param("account", leg.account().name())
                    .update();
        }
        return true;
    }

    @Override
    public boolean hasPosted(UUID paymentId, Kind kind) {
        return jdbc.sql("SELECT count(*) FROM ledger.ledger_transaction WHERE payment_id = :p AND kind = :k")
                .param("p", paymentId).param("k", kind.name()).query(Long.class).single() > 0;
    }

    @Override
    public List<Entry> entriesFor(UUID paymentId) {
        return jdbc.sql("""
                SELECT e.entry_no, t.kind, a.code, e.side, e.amount, e.created_at
                FROM ledger.ledger_entry e
                JOIN ledger.ledger_transaction t ON t.id = e.transaction_id
                JOIN ledger.ledger_account a ON a.id = e.account_id
                WHERE t.payment_id = :p ORDER BY e.entry_no
                """)
                .param("p", paymentId)
                .query((rs, n) -> new Entry(rs.getLong("entry_no"), Kind.valueOf(rs.getString("kind")),
                        Account.valueOf(rs.getString("code")), Side.valueOf(rs.getString("side")),
                        rs.getBigDecimal("amount"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    @Override
    public List<Movement> movements(Account account, java.time.Instant from, java.time.Instant to) {
        return jdbc.sql("""
                SELECT t.payment_id, t.kind, e.side, e.amount, e.created_at
                FROM ledger.ledger_entry e
                JOIN ledger.ledger_transaction t ON t.id = e.transaction_id
                JOIN ledger.ledger_account a ON a.id = e.account_id
                WHERE a.code = :account AND e.created_at >= :from AND e.created_at < :to
                ORDER BY e.entry_no
                """)
                .param("account", account.name()).param("from", from.atOffset(java.time.ZoneOffset.UTC))
                .param("to", to.atOffset(java.time.ZoneOffset.UTC))
                .query((rs, n) -> new Movement(rs.getObject("payment_id", UUID.class), Kind.valueOf(rs.getString("kind")),
                        Side.valueOf(rs.getString("side")), rs.getBigDecimal("amount"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    @Override
    public List<UUID> unbalancedTransactions() {
        return jdbc.sql("""
                SELECT transaction_id FROM ledger.ledger_entry
                GROUP BY transaction_id HAVING SUM(CASE side WHEN 'DEBIT' THEN amount ELSE -amount END) <> 0
                """).query(UUID.class).list();
    }

    @Override
    public Map<Account, BigDecimal> balances() {
        Map<Account, BigDecimal> balances = new EnumMap<>(Account.class);
        for (Account account : Account.values()) {
            balances.put(account, BigDecimal.ZERO.setScale(2));
        }
        jdbc.sql("""
                SELECT a.code, COALESCE(SUM(CASE e.side WHEN 'DEBIT' THEN e.amount ELSE -e.amount END), 0) AS balance
                FROM ledger.ledger_account a LEFT JOIN ledger.ledger_entry e ON e.account_id = a.id
                GROUP BY a.code
                """)
                .query((rs, n) -> Map.entry(Account.valueOf(rs.getString("code")), rs.getBigDecimal("balance").setScale(2)))
                .list()
                .forEach(e -> balances.put(e.getKey(), e.getValue()));
        return balances;
    }

    private static BigDecimal sum(List<Leg> legs, Side side) {
        return legs.stream().filter(l -> l.side() == side).map(Leg::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
