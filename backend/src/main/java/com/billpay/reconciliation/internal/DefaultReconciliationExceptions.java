package com.billpay.reconciliation.internal;

import com.billpay.reconciliation.ReconciliationExceptions;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
class DefaultReconciliationExceptions implements ReconciliationExceptions {

    private final ReconciliationService service;

    DefaultReconciliationExceptions(ReconciliationService service) {
        this.service = service;
    }

    @Override
    public List<Item> open() {
        return service.openItems().stream()
                .map(i -> new Item(i.id(), i.runId(), i.paymentId(), i.result(), i.detail(), i.status())).toList();
    }
}
