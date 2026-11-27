package com.billpay.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The ledger module's public API: a double-entry book. Every movement is a transaction of two or
 * more legs whose debits equal their credits; nothing is ever updated or deleted.
 */
public interface Ledger {

    enum Account {
        /** Money held at the payment gateway (an asset). */
        GATEWAY_CLEARING,
        /** Customer money received and not yet passed on. */
        USER_FUNDS,
        /** Owed to billers for confirmed payments. */
        BILLER_PAYABLE,
        /** Convenience fees earned. */
        PLATFORM_FEE,
        /** Refunds started and not yet settled. */
        REFUND_CLEARING
    }

    enum Kind { CAPTURE, BILLER_PAY, FEE, REFUND, REFUND_SETTLED }

    enum Side { DEBIT, CREDIT }

    record Leg(Account account, Side side, BigDecimal amount) {

        public static Leg debit(Account account, BigDecimal amount) {
            return new Leg(account, Side.DEBIT, amount);
        }

        public static Leg credit(Account account, BigDecimal amount) {
            return new Leg(account, Side.CREDIT, amount);
        }
    }

    record Entry(long entryNo, Kind kind, Account account, Side side, BigDecimal amount, Instant at) {
    }

    /**
     * Posts a balanced transaction for a payment. Single-shot per (payment, kind): posting the same
     * kind again is ignored and returns false, so retried work never posts twice. Must run inside
     * the caller's transaction, so the posting commits together with the state change.
     *
     * @throws IllegalArgumentException if the legs do not balance (the database would refuse too)
     */
    boolean post(UUID paymentId, Kind kind, String memo, List<Leg> legs);

    boolean hasPosted(UUID paymentId, Kind kind);

    List<Entry> entriesFor(UUID paymentId);

    record Movement(UUID paymentId, Kind kind, Side side, BigDecimal amount, Instant at) {
    }

    /** Every entry on one account in a time window, for settlement reports. */
    List<Movement> movements(Account account, Instant from, Instant to);

    /** Ids of transactions whose entries do not balance (should always be empty: the database refuses them). */
    List<UUID> unbalancedTransactions();

    /** Balance per account: debits minus credits. */
    Map<Account, BigDecimal> balances();
}
