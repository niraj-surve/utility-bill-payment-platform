package com.billpay.ops.internal;

import com.billpay.reconciliation.ReconciliationExceptions;
import java.util.List;
import org.springframework.stereotype.Component;

/** Reconciliation mismatches in the operator work queue. */
@Component
class ReconciliationQueueSection implements QueueSection {

    private final ReconciliationExceptions exceptions;

    ReconciliationQueueSection(ReconciliationExceptions exceptions) {
        this.exceptions = exceptions;
    }

    @Override
    public String name() {
        return "reconciliation_exceptions";
    }

    @Override
    public List<?> items() {
        return exceptions.open();
    }
}
