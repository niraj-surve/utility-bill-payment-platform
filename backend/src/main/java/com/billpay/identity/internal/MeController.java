package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in customer's own profile. Who "me" is comes only from the token, never from the request. */
@RestController
class MeController {

    private final UserRepository users;

    MeController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/api/v1/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    UserProfile me(@AuthenticationPrincipal Jwt token) {
        return users.findById(UUID.fromString(token.getSubject()))
                .map(UserProfile::of)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED, "Sign in to continue."));
    }
}
