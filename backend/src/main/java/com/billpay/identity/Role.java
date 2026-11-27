package com.billpay.identity;

/** The four roles (FR-ID-3). Every endpoint lists which roles may call it. */
public enum Role {
    /** A consumer paying their own bills. The only role that can self-register. */
    CUSTOMER,
    /** A biller's admin, bound to exactly one biller (FR-ID-5). */
    BILLER_USER,
    /** Back-office staff: payment queue, disputes, refunds. */
    OPERATOR,
    /** Back-office lead: everything an operator does, plus approvals and staff accounts. */
    SUPERVISOR
}
