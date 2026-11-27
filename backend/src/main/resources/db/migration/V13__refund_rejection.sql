-- A second operator can reject a refund request (Back-office API: refund approval).
ALTER TABLE payments.refund DROP CONSTRAINT refund_status_check;
ALTER TABLE payments.refund ADD CONSTRAINT refund_status_check
    CHECK (status IN ('AWAITING_APPROVAL', 'REQUESTED', 'CREATED', 'PROCESSED', 'FAILED', 'REJECTED'));
