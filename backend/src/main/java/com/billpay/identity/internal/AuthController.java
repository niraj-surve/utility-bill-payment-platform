package com.billpay.identity.internal;

import com.billpay.identity.Role;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sign-up, sign-in, token refresh and sign-out under /api/v1/auth.
 * <p>
 * Token delivery (Security Design): the access token is returned in the JSON body and the app
 * keeps it in memory. The refresh token goes into an HttpOnly cookie that page scripts cannot
 * read, scoped to /api/v1/auth so it is sent only to these endpoints. Non-browser clients (tests,
 * scripts) send {@code X-Client: api} and get the refresh token in the body instead.
 * <p>
 * Refresh and logout also require the {@code X-Client} header. A malicious site can make a
 * browser send cookies, but not custom headers, so this blocks cross-site request forgery.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    static final String CLIENT_HEADER = "X-Client";
    private static final String COOKIE_PATH = "/api/v1/auth";

    private final RegistrationService registration;
    private final LoginService login;
    private final AccessTokens accessTokens;
    private final RefreshTokens refreshTokens;
    private final RefreshTokenProperties refreshProperties;
    private final BillerMembershipRepository billerMemberships;

    AuthController(RegistrationService registration, LoginService login, AccessTokens accessTokens,
            RefreshTokens refreshTokens, RefreshTokenProperties refreshProperties,
            BillerMembershipRepository billerMemberships) {
        this.registration = registration;
        this.login = login;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.refreshProperties = refreshProperties;
        this.billerMemberships = billerMemberships;
    }

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Pattern(regexp = "\\+?[1-9][0-9]{9,14}", message = "must be 10 to 15 digits, optionally starting with +")
            String phone,
            @NotNull String password) {
    }

    record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    /** Body of refresh and logout for non-browser clients; browsers send the cookie instead. */
    record RefreshRequest(@Nullable String refreshToken) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TokenResponse(String accessToken, String tokenType, long expiresIn, @Nullable String refreshToken) {
    }

    /** POST /auth/register: 201 with the new customer's profile. */
    @PostMapping("/register")
    ResponseEntity<UserProfile> register(@Valid @RequestBody RegisterRequest request) {
        UserAccount user = registration.registerCustomer(request.email(), request.phone(), request.password());
        return ResponseEntity.created(URI.create("/api/v1/me")).body(UserProfile.of(user));
    }

    /** POST /auth/login: an access token, plus a refresh token that starts a new token family. */
    @PostMapping("/login")
    ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request,
            @RequestHeader(name = CLIENT_HEADER, required = false) @Nullable String client,
            HttpServletRequest http) {
        // The caller's IP address, for the per-IP limit. Behind a proxy this needs the
        // forwarded-headers setting, added with the edge container.
        UserAccount user = login.authenticate(request.email(), request.password(), http.getRemoteAddr());
        UUID billerId = billerIdFor(user);   // checked before any refresh token is created
        return tokens(user, billerId, refreshTokens.startFamily(user), client);
    }

    /** POST /auth/refresh: swaps a refresh token for a new access token and a new refresh token. */
    @PostMapping("/refresh")
    ResponseEntity<TokenResponse> refresh(
            @RequestHeader(name = CLIENT_HEADER, required = false) @Nullable String client,
            @CookieValue(name = "${billpay.security.refresh-token.cookie-name:billpay_refresh}", required = false)
            @Nullable String cookieToken,
            @RequestBody(required = false) @Nullable RefreshRequest body) {
        requireClientHeader(client);
        String presented = presentedToken(client, cookieToken, body);
        if (presented == null) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED, "No refresh token was sent. Sign in again.");
        }
        try {
            RefreshTokens.Rotated rotated = refreshTokens.rotate(presented);
            return tokens(rotated.user(), billerIdFor(rotated.user()), rotated.refreshToken(), client);
        } catch (ApiException rejected) {
            // Also delete the dead cookie, so the browser stops sending it.
            throw new ApiException(rejected.code(), rejected.getMessage(), rejected.violations(),
                    Map.of(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString()));
        }
    }

    /** POST /auth/logout: revokes the refresh token family. The access token expires on its own. */
    @PostMapping("/logout")
    ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt caller,
            @RequestHeader(name = CLIENT_HEADER, required = false) @Nullable String client,
            @CookieValue(name = "${billpay.security.refresh-token.cookie-name:billpay_refresh}", required = false)
            @Nullable String cookieToken,
            @RequestBody(required = false) @Nullable RefreshRequest body) {
        requireClientHeader(client);
        String presented = presentedToken(client, cookieToken, body);
        if (presented != null) {
            refreshTokens.revokeFamily(presented, UUID.fromString(caller.getSubject()));
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    private ResponseEntity<TokenResponse> tokens(UserAccount user, @Nullable UUID billerId, String refreshToken,
            @Nullable String client) {
        AccessTokens.Issued access = accessTokens.issue(user, billerId);
        boolean apiClient = "api".equalsIgnoreCase(client);
        TokenResponse body = new TokenResponse(access.value(), "Bearer", access.expiresIn().toSeconds(),
                apiClient ? refreshToken : null);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(refreshToken, refreshProperties.ttl()).toString())
                .body(body);
    }

    /**
     * FR-ID-5: a biller user's biller goes into the signed token. A biller user who is not
     * linked to a biller is a setup mistake, so they are refused rather than given a token.
     */
    private @Nullable UUID billerIdFor(UserAccount user) {
        if (user.role() != Role.BILLER_USER) {
            return null;
        }
        return billerMemberships.billerIdOf(user.id()).orElseThrow(() -> new ApiException(ErrorCode.FORBIDDEN,
                "This biller account is not linked to a biller yet. Contact support."));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(refreshProperties.cookieName(), value)
                .httpOnly(true)                              // page scripts cannot read it
                .secure(refreshProperties.cookieSecure())    // HTTPS only
                .sameSite("Strict")                          // never sent on requests from other sites
                .path(COOKIE_PATH)                           // only sent to /api/v1/auth/*
                .maxAge(maxAge)
                .build();
    }

    private static @Nullable String presentedToken(@Nullable String client, @Nullable String cookieToken,
            @Nullable RefreshRequest body) {
        if ("api".equalsIgnoreCase(client) && body != null && body.refreshToken() != null) {
            return body.refreshToken();
        }
        return cookieToken;
    }

    private static void requireClientHeader(@Nullable String client) {
        if (client == null || client.isBlank()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Send the " + CLIENT_HEADER + " header with this request.");
        }
    }
}
