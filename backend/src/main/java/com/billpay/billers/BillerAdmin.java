package com.billpay.billers;

import java.util.List;
import java.util.UUID;

/** Supervisor actions on the biller registry. */
public interface BillerAdmin {

    record BillerView(UUID id, String code, String name, BillerCategory category, String status, String breakerState) {
    }

    List<BillerView> all();

    /** ACTIVE or DISABLED; audited with the actor. */
    BillerView setStatus(UUID billerId, String status, String actorId, String actorRole, String ip);
}
