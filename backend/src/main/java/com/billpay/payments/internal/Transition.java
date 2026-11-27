package com.billpay.payments.internal;

import static com.billpay.payments.PaymentState.BILLER_CONFIRMED;
import static com.billpay.payments.PaymentState.BILLER_UNKNOWN;
import static com.billpay.payments.PaymentState.COMPLETED;
import static com.billpay.payments.PaymentState.FAILED;
import static com.billpay.payments.PaymentState.GATEWAY_PAID;
import static com.billpay.payments.PaymentState.INITIATED;
import static com.billpay.payments.PaymentState.MANUAL_REVIEW;
import static com.billpay.payments.PaymentState.REFUNDED;
import static com.billpay.payments.PaymentState.REFUND_PENDING;

import com.billpay.payments.PaymentState;
import java.util.Arrays;
import java.util.Optional;

/**
 * The 13 legal transitions (Architecture: payment state machine). This table is the only place
 * in the code that decides whether a payment may move from one state to another; a unit test
 * tries all 81 state pairs and checks that exactly these 13 are allowed.
 */
enum Transition {

    /* 1 */ GATEWAY_PAID_WEBHOOK(INITIATED, GATEWAY_PAID),
    /* 2 */ CHECKOUT_FAILED(INITIATED, FAILED),
    /* 3 */ BILLER_ACCEPTED(GATEWAY_PAID, BILLER_CONFIRMED),
    /* 4 */ RECEIPT_ISSUED(BILLER_CONFIRMED, COMPLETED),
    /* 5 */ BILLER_TIMED_OUT(GATEWAY_PAID, BILLER_UNKNOWN),
    /* 6 */ STATUS_CHECK_ACCEPTED(BILLER_UNKNOWN, BILLER_CONFIRMED),
    /* 7 */ BILLER_REJECTED(GATEWAY_PAID, REFUND_PENDING),
    /* 8 */ STATUS_CHECK_REJECTED(BILLER_UNKNOWN, REFUND_PENDING),
    /* 9 */ STATUS_CHECK_AMOUNT_MISMATCH(BILLER_UNKNOWN, MANUAL_REVIEW),
    /* 10 */ REFUND_PROCESSED(REFUND_PENDING, REFUNDED),
    /* 11 */ REFUND_FAILED(REFUND_PENDING, MANUAL_REVIEW),
    /* 12 */ SUPERVISOR_CONFIRMS_BILLER(MANUAL_REVIEW, BILLER_CONFIRMED),
    /* 13 */ SUPERVISOR_REFUNDS(MANUAL_REVIEW, REFUND_PENDING);

    final PaymentState from;
    final PaymentState to;

    Transition(PaymentState from, PaymentState to) {
        this.from = from;
        this.to = to;
    }

    static Optional<Transition> between(PaymentState from, PaymentState to) {
        return Arrays.stream(values()).filter(t -> t.from == from && t.to == to).findFirst();
    }
}
