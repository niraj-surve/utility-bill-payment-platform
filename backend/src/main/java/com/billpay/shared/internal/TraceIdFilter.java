package com.billpay.shared.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request a trace id. It is returned as {@code X-Trace-Id}, printed on every log line
 * written while handling the request, and included in error responses, so a user can quote it
 * and support can find the matching logs. A caller's {@code X-Request-Id} is logged as well.
 * <p>
 * Runs first, before Spring Security, so that sign-in errors carry a trace id too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class TraceIdFilter extends OncePerRequestFilter {

    static final String TRACE_ID = "trace_id";
    private static final String REQUEST_ID = "request_id";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        byte[] bytes = new byte[16];
        ThreadLocalRandom.current().nextBytes(bytes);
        String traceId = HexFormat.of().formatHex(bytes);

        MDC.put(TRACE_ID, traceId);
        String requestId = request.getHeader("X-Request-Id");
        if (requestId != null && SAFE_REQUEST_ID.matcher(requestId).matches()) { // never log raw input
            MDC.put(REQUEST_ID, requestId);
        }
        response.setHeader("X-Trace-Id", traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TRACE_ID);
            MDC.remove(REQUEST_ID);
        }
    }
}
