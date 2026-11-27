package com.billpay.shared;

/** One entry in a validation error's {@code errors} array: which field failed and why. */
public record FieldViolation(String field, String message) {
}
