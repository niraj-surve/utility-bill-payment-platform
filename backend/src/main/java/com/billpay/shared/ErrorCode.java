package com.billpay.shared;

import org.springframework.http.HttpStatus;

/**
 * Stable error codes from the API Specification's error catalogue. Clients switch on the code,
 * never on the message text, so a code never changes meaning once published. New codes are
 * added here as each feature is built.
 */
public enum ErrorCode {

    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "The request is not valid"),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Sign-in required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Wrong email or password"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "Not allowed"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found"),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "Email already registered"),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Account locked"),
    ACCOUNT_ALREADY_LINKED(HttpStatus.CONFLICT, "Account already linked"),
    CONSUMER_NOT_FOUND(HttpStatus.UNPROCESSABLE_CONTENT, "Consumer number not found"),
    BILLER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Biller temporarily unavailable"),
    BILL_ALREADY_PAID(HttpStatus.CONFLICT, "Bill already paid"),
    BILL_NOT_PAYABLE(HttpStatus.UNPROCESSABLE_CONTENT, "Bill not payable"),
    AMOUNT_OUT_OF_RANGE(HttpStatus.UNPROCESSABLE_CONTENT, "Amount out of range"),
    AMOUNT_NOT_BILL_AMOUNT(HttpStatus.UNPROCESSABLE_CONTENT, "Amount differs from the bill"),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Idempotency-Key required"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "Idempotency-Key reused"),
    GATEWAY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Payment gateway temporarily unavailable"),
    INVALID_WEBHOOK_SIGNATURE(HttpStatus.UNAUTHORIZED, "Invalid webhook signature"),
    RECEIPT_NOT_READY(HttpStatus.CONFLICT, "Receipt not ready"),
    PAYMENT_NOT_REFUNDABLE(HttpStatus.CONFLICT, "Payment cannot be refunded"),
    SECOND_APPROVER_REQUIRED(HttpStatus.CONFLICT, "Second approver required"),
    SAME_APPROVER(HttpStatus.FORBIDDEN, "Approver must be another person"),
    STATE_CONFLICT(HttpStatus.CONFLICT, "Not possible in the current state"),
    DISPUTE_ALREADY_OPEN(HttpStatus.CONFLICT, "Dispute already open"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");

    private final HttpStatus status;
    private final String title;

    ErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}
