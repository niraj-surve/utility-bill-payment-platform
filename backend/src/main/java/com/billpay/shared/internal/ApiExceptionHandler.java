package com.billpay.shared.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.FieldViolation;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into the API's one error format: an RFC 9457 problem
 * ({@code application/problem+json}) with {@code type}, {@code title}, {@code status},
 * {@code detail}, a stable {@code code} and the request's {@code trace_id}. Validation errors
 * add an {@code errors} array of {@code {field, message}}.
 * <p>
 * Extends Spring's handler so framework errors (unknown path, wrong method, bad media type)
 * get the same format instead of Spring's defaults.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApiException(ApiException ex) {
        ProblemDetail problem = problem(ex.code(), ex.getMessage());
        if (!ex.violations().isEmpty()) {
            problem.setProperty("errors", ex.violations());
        }
        HttpHeaders headers = new HttpHeaders();
        ex.headers().forEach(headers::add);
        return ResponseEntity.status(ex.code().status()).headers(headers).body(problem);
    }

    /** An endpoint's role check ({@code @PreAuthorize}) refused the caller. */
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(problem(ErrorCode.FORBIDDEN, "Your role cannot do this."));
    }

    /** Anything unexpected: log it with the trace id, and never leak internals to the caller. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex) {
        log.error("Unhandled error", ex);
        ProblemDetail problem = problem(ErrorCode.INTERNAL_ERROR,
                "An unexpected error occurred. Quote the trace_id to support.");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldViolation(snakeCase(error.getField()), error.getDefaultMessage()))
                .toList();
        ProblemDetail problem = problem(ErrorCode.VALIDATION_FAILED, "One or more fields are not valid.");
        problem.setProperty("errors", violations);
        return ResponseEntity.badRequest().body(problem);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(ErrorCode.VALIDATION_FAILED, "The request body is missing or is not valid JSON.");
        return ResponseEntity.badRequest().body(problem);
    }

    /**
     * Framework errors (unknown path, wrong method, ...) end here. Spring builds the problem body
     * inside the base method, so let it run first, then add our code and trace id.
     */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            String code = switch (statusCode.value()) {
                case 400 -> ErrorCode.VALIDATION_FAILED.name();
                case 404 -> ErrorCode.NOT_FOUND.name();
                default -> HttpStatus.valueOf(statusCode.value()).name();
            };
            problem.setType(typeFor(code));
            problem.setProperty("code", code);
            problem.setProperty("trace_id", MDC.get(TraceIdFilter.TRACE_ID));
        }
        return response;
    }

    private static ProblemDetail problem(ErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        problem.setType(typeFor(code.name()));
        problem.setTitle(code.title());
        problem.setProperty("code", code.name());
        problem.setProperty("trace_id", MDC.get(TraceIdFilter.TRACE_ID));
        return problem;
    }

    private static URI typeFor(String code) {
        return URI.create("urn:billpay:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** Java field names are camelCase; the JSON (and so the error) uses snake_case. */
    static String snakeCase(String field) {
        return field.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
