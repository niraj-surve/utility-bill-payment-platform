package com.billpay.disputes.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The three doors into disputes: customers (/disputes), billers (/biller/disputes) and staff (/ops/disputes). */
@RestController
class DisputeController {

    record RaiseBody(@NotNull UUID paymentId, @NotBlank @Size(max = 80) String reason, @NotBlank @Size(max = 4000) String description) {
    }

    record CommentBody(@NotBlank @Size(max = 4000) String body, @Nullable String visibility) {
    }

    record ResolutionBody(@NotBlank String status, @NotBlank String resolution) {
    }

    private final DisputeService disputes;

    DisputeController(DisputeService disputes) {
        this.disputes = disputes;
    }

    // ----- Customers -----

    @PostMapping("/api/v1/disputes")
    @PreAuthorize("hasRole('CUSTOMER')")
    ResponseEntity<DisputeService.Dispute> raise(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key, @Valid @RequestBody RaiseBody body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(disputes.raise(caller(caller, request), body.paymentId(), body.reason(), body.description(), key));
    }

    @GetMapping("/api/v1/disputes")
    @PreAuthorize("hasRole('CUSTOMER')")
    Map<String, List<DisputeService.Dispute>> mine(@AuthenticationPrincipal Jwt caller, HttpServletRequest request) {
        return Map.of("items", disputes.list(caller(caller, request), null));
    }

    @GetMapping("/api/v1/disputes/{id}")
    @PreAuthorize("hasRole('CUSTOMER')")
    DisputeService.Dispute one(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id) {
        return disputes.get(caller(caller, request), id);
    }

    @PostMapping("/api/v1/disputes/{id}/comments")
    @PreAuthorize("hasRole('CUSTOMER')")
    DisputeService.Dispute customerComment(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody CommentBody body) {
        return disputes.comment(caller(caller, request), id, body.body(), "SHARED");
    }

    // ----- Biller users -----

    @PostMapping("/api/v1/biller/disputes")
    @PreAuthorize("hasRole('BILLER_USER')")
    ResponseEntity<DisputeService.Dispute> billerRaise(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key, @Valid @RequestBody RaiseBody body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(disputes.raise(caller(caller, request), body.paymentId(), body.reason(), body.description(), key));
    }

    @GetMapping("/api/v1/biller/disputes")
    @PreAuthorize("hasRole('BILLER_USER')")
    Map<String, List<DisputeService.Dispute>> billerList(@AuthenticationPrincipal Jwt caller, HttpServletRequest request) {
        return Map.of("items", disputes.list(caller(caller, request), null));
    }

    @GetMapping("/api/v1/biller/disputes/{id}")
    @PreAuthorize("hasRole('BILLER_USER')")
    DisputeService.Dispute billerOne(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id) {
        return disputes.get(caller(caller, request), id);
    }

    @PostMapping("/api/v1/biller/disputes/{id}/comments")
    @PreAuthorize("hasRole('BILLER_USER')")
    DisputeService.Dispute billerComment(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody CommentBody body) {
        return disputes.comment(caller(caller, request), id, body.body(), "SHARED");
    }

    // ----- Operators and supervisors -----

    @GetMapping("/api/v1/ops/disputes")
    @PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
    Map<String, List<DisputeService.Dispute>> queue(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @RequestParam(required = false) @Nullable String status) {
        return Map.of("items", disputes.list(caller(caller, request), status));
    }

    @GetMapping("/api/v1/ops/disputes/{id}")
    @PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
    DisputeService.Dispute opsOne(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id) {
        return disputes.get(caller(caller, request), id);
    }

    /** visibility CUSTOMER (shared with the customer and biller) or INTERNAL (staff only). */
    @PostMapping("/api/v1/ops/disputes/{id}/comments")
    @PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
    DisputeService.Dispute opsComment(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody CommentBody body) {
        return disputes.comment(caller(caller, request), id, body.body(), "INTERNAL".equals(body.visibility()) ? "INTERNAL" : "SHARED");
    }

    @PostMapping("/api/v1/ops/disputes/{id}/resolution")
    @PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
    DisputeService.Dispute resolve(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody ResolutionBody body) {
        return disputes.resolve(caller(caller, request), id, body.status(), body.resolution());
    }

    private static DisputeService.Caller caller(Jwt jwt, HttpServletRequest request) {
        String biller = jwt.getClaimAsString("biller_id");
        return new DisputeService.Caller(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"),
                biller == null ? null : UUID.fromString(biller), request.getRemoteAddr());
    }
}
