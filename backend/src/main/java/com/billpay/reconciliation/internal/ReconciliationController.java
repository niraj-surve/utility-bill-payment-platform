package com.billpay.reconciliation.internal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** /api/v1/ops/reconciliation: daily runs, their items, a supervisor-triggered run and item resolution. */
@RestController
@RequestMapping("/api/v1/ops/reconciliation")
@PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
class ReconciliationController {

    record TriggerBody(@NotNull LocalDate runDate) {
    }

    record ResolutionBody(@NotBlank String status, @NotBlank String note) {
    }

    private final ReconciliationService service;

    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @GetMapping("/runs")
    Map<String, List<ReconciliationService.Run>> runs() {
        return Map.of("items", service.runs());
    }

    @GetMapping("/runs/{id}/items")
    Map<String, List<ReconciliationService.Item>> items(@PathVariable UUID id, @RequestParam(required = false) @Nullable String result) {
        return Map.of("items", service.items(id, result));
    }

    /** Idempotent per run date: the same date returns the existing run. */
    @PostMapping("/runs")
    @PreAuthorize("hasRole('SUPERVISOR')")
    ResponseEntity<ReconciliationService.Run> trigger(@AuthenticationPrincipal Jwt caller, @Valid @RequestBody TriggerBody body) {
        return ResponseEntity.accepted().body(service.start(body.runDate(), caller.getSubject()));
    }

    @PostMapping("/items/{id}/resolution")
    ReconciliationService.Item resolve(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody ResolutionBody body) {
        return service.resolveItem(id, body.status(), body.note(), caller.getSubject(), caller.getClaimAsString("role"), request.getRemoteAddr());
    }
}
