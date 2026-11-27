package com.billpay.identity.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public sign-up and sign-in endpoints under /api/v1/auth. */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final RegistrationService registration;

    AuthController(RegistrationService registration) {
        this.registration = registration;
    }

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Pattern(regexp = "\\+?[1-9][0-9]{9,14}", message = "must be 10 to 15 digits, optionally starting with +")
            String phone,
            @NotNull String password) {
    }

    /** POST /auth/register: 201 with the new customer's profile. */
    @PostMapping("/register")
    ResponseEntity<UserProfile> register(@Valid @RequestBody RegisterRequest request) {
        UserAccount user = registration.registerCustomer(request.email(), request.phone(), request.password());
        return ResponseEntity.created(URI.create("/api/v1/me")).body(UserProfile.of(user));
    }
}
