package com.billpay.disputes.internal;

import com.billpay.disputes.OpenDisputes;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
class DefaultOpenDisputes implements OpenDisputes {

    private final DisputeService disputes;

    DefaultOpenDisputes(DisputeService disputes) {
        this.disputes = disputes;
    }

    @Override
    public List<Item> open() {
        return disputes.open().stream()
                .map(d -> new Item(d.id(), d.paymentId(), d.raisedByRole(), d.status(), d.reason(), d.createdAt())).toList();
    }
}
