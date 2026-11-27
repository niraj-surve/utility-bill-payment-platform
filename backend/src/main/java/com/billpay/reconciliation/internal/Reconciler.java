package com.billpay.reconciliation.internal;

import com.billpay.billers.BillerService;
import com.billpay.billers.BillerStatusResult;
import com.billpay.ledger.Ledger;
import com.billpay.payments.PaymentQueries;
import com.billpay.payments.PaymentState;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Compares one payment four ways: our state, our ledger, the gateway and the biller. The result
 * names the first thing that does not agree, with the three amounts for the operator.
 */
@Component
class Reconciler {

    record Finding(String result, BigDecimal gatewayAmount, BigDecimal ledgerAmount, BigDecimal billerAmount, String detail) {
    }

    private static final Set<PaymentState> CAPTURED = EnumSet.of(PaymentState.GATEWAY_PAID, PaymentState.BILLER_CONFIRMED,
            PaymentState.COMPLETED, PaymentState.BILLER_UNKNOWN, PaymentState.REFUND_PENDING, PaymentState.REFUNDED,
            PaymentState.MANUAL_REVIEW);

    private final Ledger ledger;
    private final BillerService billers;

    Reconciler(Ledger ledger, BillerService billers) {
        this.ledger = ledger;
        this.billers = billers;
    }

    Finding check(PaymentQueries.ReconciliationView p) {
        BigDecimal gatewayAmount = p.gatewayAmountPaise() == null ? null : BigDecimal.valueOf(p.gatewayAmountPaise(), 2);
        boolean gatewayPaid = "PAID".equals(p.gatewayOrderStatus());
        Set<Ledger.Kind> posted = ledger.entriesFor(p.id()).stream().map(Ledger.Entry::kind).collect(Collectors.toSet());
        BigDecimal captured = ledger.entriesFor(p.id()).stream()
                .filter(e -> e.kind() == Ledger.Kind.CAPTURE && e.side() == Ledger.Side.DEBIT)
                .map(Ledger.Entry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal ledgerAmount = posted.contains(Ledger.Kind.CAPTURE) ? captured : null;

        // Money captured at the gateway that our records do not show (for example paid after it failed).
        if (gatewayPaid && !CAPTURED.contains(p.state())) {
            return new Finding("MISSING_LEDGER_ENTRY", gatewayAmount, ledgerAmount, null,
                    "The gateway captured this payment but it is " + p.state());
        }
        if (CAPTURED.contains(p.state())) {
            if (!gatewayPaid) {
                return new Finding("MISSING_AT_GATEWAY", gatewayAmount, ledgerAmount, null, "No captured gateway payment for a " + p.state() + " payment");
            }
            if (gatewayAmount != null && gatewayAmount.compareTo(p.total()) != 0) {
                return new Finding("AMOUNT_MISMATCH", gatewayAmount, ledgerAmount, null, "Gateway amount differs from the total");
            }
            for (Ledger.Kind required : requiredPostings(p.state())) {
                if (!posted.contains(required)) {
                    return new Finding("MISSING_LEDGER_ENTRY", gatewayAmount, ledgerAmount, null, "No " + required + " posting");
                }
            }
        }
        if (p.state() == PaymentState.COMPLETED || p.state() == PaymentState.REFUNDED) {
            BillerStatusResult atBiller = billers.status(p.billerId(), p.id().toString());
            BigDecimal billerAmount = atBiller instanceof BillerStatusResult.Accepted a ? a.amount() : null;
            if (p.state() == PaymentState.COMPLETED) {
                if (atBiller instanceof BillerStatusResult.NotFound) {
                    return new Finding("MISSING_AT_BILLER", gatewayAmount, ledgerAmount, null, "The biller has no record of this payment");
                }
                if (billerAmount != null && billerAmount.compareTo(p.amount()) != 0) {
                    return new Finding("AMOUNT_MISMATCH", gatewayAmount, ledgerAmount, billerAmount, "Biller amount differs from the bill amount");
                }
            } else if (billerAmount != null) {
                return new Finding("REFUNDED_BUT_BILLER_PAID", gatewayAmount, ledgerAmount, billerAmount,
                        "We refunded the customer, but the biller also kept the money");
            }
            return new Finding("MATCHED", gatewayAmount, ledgerAmount, billerAmount, null);
        }
        return new Finding("MATCHED", gatewayAmount, ledgerAmount, null, null);
    }

    private static List<Ledger.Kind> requiredPostings(PaymentState state) {
        return switch (state) {
            case BILLER_CONFIRMED, COMPLETED -> List.of(Ledger.Kind.CAPTURE, Ledger.Kind.BILLER_PAY);
            case REFUND_PENDING -> List.of(Ledger.Kind.CAPTURE, Ledger.Kind.REFUND);
            case REFUNDED -> List.of(Ledger.Kind.CAPTURE, Ledger.Kind.REFUND, Ledger.Kind.REFUND_SETTLED);
            default -> List.of(Ledger.Kind.CAPTURE);
        };
    }
}
