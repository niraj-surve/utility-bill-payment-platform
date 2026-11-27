package com.billpay.shared;

import java.util.List;
import java.util.Map;

/**
 * Thrown by any module to answer a request with an error from the catalogue. The shared error
 * handler turns it into an RFC 9457 problem response with the code, a trace id and, for
 * validation errors, the list of fields that failed.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldViolation> violations;
    private final Map<String, String> headers;

    public ApiException(ErrorCode code, String detail) {
        this(code, detail, List.of(), Map.of());
    }

    public ApiException(ErrorCode code, String detail, List<FieldViolation> violations, Map<String, String> headers) {
        super(detail);
        this.code = code;
        this.violations = List.copyOf(violations);
        this.headers = Map.copyOf(headers);
    }

    /** A 400 VALIDATION_FAILED for one field, for rules that annotations cannot express. */
    public static ApiException invalidField(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "One or more fields are not valid.",
                List.of(new FieldViolation(field, message)), Map.of());
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldViolation> violations() {
        return violations;
    }

    /** Extra response headers, such as Retry-After. */
    public Map<String, String> headers() {
        return headers;
    }
}
