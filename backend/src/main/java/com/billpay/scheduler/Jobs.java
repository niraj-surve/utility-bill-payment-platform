package com.billpay.scheduler;

import java.time.Instant;
import java.util.Map;

/**
 * The scheduler module's public API: ask for work to be done later, reliably (ADR-009).
 * <p>
 * Call {@link #schedule} inside the same transaction as the change that needs the work; then
 * either both are saved or neither is. The dedupe key makes scheduling idempotent: the same key
 * twice keeps the first job.
 */
public interface Jobs {

    /**
     * @param type        the handler's {@link JobHandler#type()}
     * @param dedupeKey   unique for this piece of business work, e.g. "biller-pay:{paymentId}"
     * @param payload     small JSON-friendly values the handler needs
     * @param runAt       not before this time
     * @param maxAttempts after this many failed attempts the job is marked DEAD for operators
     * @return true if a new job was created, false if one with this key already existed
     */
    boolean schedule(String type, String dedupeKey, Map<String, String> payload, Instant runAt, int maxAttempts);

    /** Moves a waiting job forward to now (for example when a biller says "the result is ready"). */
    boolean runNow(String dedupeKey);
}
