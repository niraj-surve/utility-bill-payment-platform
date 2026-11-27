package com.billpay.payments;

/**
 * The nine states of a payment (Architecture: payment state machine). Each has fixed wording for
 * customers (UI/UX Design: Status wording): no state names or error codes ever reach the screen.
 */
public enum PaymentState {

    INITIATED("Waiting for your payment", false),
    GATEWAY_PAID("Payment received, paying your biller", false),
    BILLER_CONFIRMED("Biller has accepted your payment", false),
    COMPLETED("Paid", true),
    BILLER_UNKNOWN("We are confirming this with your biller", false),
    FAILED("Payment did not go through", true),
    REFUND_PENDING("Refund on its way", false),
    REFUNDED("Refunded", true),
    MANUAL_REVIEW("Our team is checking this payment", false);

    private final String displayStatus;
    private final boolean terminal;

    PaymentState(String displayStatus, boolean terminal) {
        this.displayStatus = displayStatus;
        this.terminal = terminal;
    }

    /** What the customer reads. */
    public String displayStatus() {
        return displayStatus;
    }

    /** No transition ever leaves a terminal state. */
    public boolean isTerminal() {
        return terminal;
    }
}
