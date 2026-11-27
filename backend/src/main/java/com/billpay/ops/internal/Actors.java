package com.billpay.ops.internal;

import com.billpay.payments.PaymentOperations;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

/** Who is acting, for the audit trail: the user and role from the signed token, and the caller's IP. */
final class Actors {

    private Actors() {
    }

    static PaymentOperations.Actor of(Jwt caller, HttpServletRequest request) {
        return new PaymentOperations.Actor(caller.getSubject(), caller.getClaimAsString("role"), request.getRemoteAddr());
    }
}
