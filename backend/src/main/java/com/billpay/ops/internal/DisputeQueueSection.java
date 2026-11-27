package com.billpay.ops.internal;

import com.billpay.disputes.OpenDisputes;
import java.util.List;
import org.springframework.stereotype.Component;

/** Open disputes in the operator work queue. */
@Component
class DisputeQueueSection implements QueueSection {

    private final OpenDisputes disputes;

    DisputeQueueSection(OpenDisputes disputes) {
        this.disputes = disputes;
    }

    @Override
    public String name() {
        return "open_disputes";
    }

    @Override
    public List<?> items() {
        return disputes.open();
    }
}
