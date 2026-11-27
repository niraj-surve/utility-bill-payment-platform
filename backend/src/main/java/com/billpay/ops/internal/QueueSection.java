package com.billpay.ops.internal;

import java.util.List;

/** An extra part of the work queue (open disputes, reconciliation exceptions), contributed by other features. */
interface QueueSection {

    String name();

    List<?> items();
}
