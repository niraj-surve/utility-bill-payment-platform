package com.billpay.ledger;

import static com.billpay.ledger.Ledger.Account.GATEWAY_CLEARING;
import static com.billpay.ledger.Ledger.Account.USER_FUNDS;
import static com.billpay.ledger.Ledger.Leg.credit;
import static com.billpay.ledger.Ledger.Leg.debit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.TestcontainersConfiguration;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** The ledger's guarantees, checked by trying to break each one. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class LedgerTests {

    static final BigDecimal AMOUNT = new BigDecimal("1863.45");

    @Autowired
    Ledger ledger;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    void aBalancedPostingIsRecordedOnce() {
        UUID payment = UUID.randomUUID();

        Boolean first = transaction.execute(s -> ledger.post(payment, Ledger.Kind.CAPTURE, "test",
                List.of(debit(GATEWAY_CLEARING, AMOUNT), credit(USER_FUNDS, AMOUNT))));
        Boolean again = transaction.execute(s -> ledger.post(payment, Ledger.Kind.CAPTURE, "retry",
                List.of(debit(GATEWAY_CLEARING, AMOUNT), credit(USER_FUNDS, AMOUNT))));

        assertThat(first).isTrue();
        assertThat(again).as("same payment and kind: ignored").isFalse();
        assertThat(ledger.entriesFor(payment)).hasSize(2);
    }

    @Test
    void anUnbalancedPostingIsRefusedInJava() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> ledger.post(UUID.randomUUID(), Ledger.Kind.CAPTURE, "bad",
                List.of(debit(GATEWAY_CLEARING, AMOUNT), credit(USER_FUNDS, new BigDecimal("1863.44"))))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theDatabaseRefusesToCommitAnUnbalancedTransactionEvenWithoutOurCode() {
        UUID tx = Ids.newId();
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> {
            jdbc.sql("INSERT INTO ledger.ledger_transaction (id, payment_id, kind, memo) VALUES (:id, :p, 'CAPTURE', 'raw')")
                    .param("id", tx).param("p", UUID.randomUUID()).update();
            jdbc.sql("""
                    INSERT INTO ledger.ledger_entry (transaction_id, account_id, amount, side)
                    SELECT :tx, id, 100, 'DEBIT' FROM ledger.ledger_account WHERE code = 'GATEWAY_CLEARING'
                    """).param("tx", tx).update();
        }))
                // The deferred trigger fires at COMMIT, so the commit itself is refused.
                .isInstanceOf(TransactionSystemException.class)
                .rootCause().hasMessageContaining("not balanced");

        assertThat(jdbc.sql("SELECT count(*) FROM ledger.ledger_transaction WHERE id = :id").param("id", tx)
                .query(Long.class).single()).isZero();
    }

    @Test
    void entriesCanNeverBeChangedOrDeleted() {
        UUID payment = UUID.randomUUID();
        transaction.executeWithoutResult(s -> ledger.post(payment, Ledger.Kind.CAPTURE, "test",
                List.of(debit(GATEWAY_CLEARING, AMOUNT), credit(USER_FUNDS, AMOUNT))));
        long entryNo = ledger.entriesFor(payment).getFirst().entryNo();

        assertThatThrownBy(() -> jdbc.sql("UPDATE ledger.ledger_entry SET amount = 1 WHERE entry_no = :n").param("n", entryNo).update())
                .hasMessageContaining("insert-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM ledger.ledger_entry WHERE entry_no = :n").param("n", entryNo).update())
                .hasMessageContaining("insert-only");
    }

    @Test
    void aPostingOnlyHappensInsideTheCallersTransaction() {
        assertThatThrownBy(() -> ledger.post(UUID.randomUUID(), Ledger.Kind.CAPTURE, "alone",
                List.of(debit(GATEWAY_CLEARING, AMOUNT), credit(USER_FUNDS, AMOUNT))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void theWholeBookAlwaysBalances() {
        BigDecimal sum = ledger.balances().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);

        assertThat(sum).isEqualByComparingTo("0");
    }
}
