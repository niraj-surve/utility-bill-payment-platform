package com.billpay.audit;

import java.util.Map;

/**
 * The audit module's public API (FR-OP-7, ADR-019): records who did what, with before and after
 * values, in the same transaction as the action itself, so an action can never happen without
 * its audit row or the other way round. The trail is insert-only.
 */
public interface Audit {

    /** Who acted. Use {@link #system(String)} for the platform itself. */
    record Actor(String id, String role, String ip) {

        public static Actor system(String name) {
            return new Actor(name, "SYSTEM", null);
        }
    }

    /** Must be called inside the transaction of the action it records. */
    void record(Actor actor, String action, String entityType, String entityId, Map<String, Object> detail);
}
