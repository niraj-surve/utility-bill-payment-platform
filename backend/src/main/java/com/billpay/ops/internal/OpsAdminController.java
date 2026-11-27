package com.billpay.ops.internal;

import com.billpay.billers.BillerAdmin;
import com.billpay.identity.Role;
import com.billpay.identity.UserAdmin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Supervisor administration: billers and accounts. Everything here is audited. */
@RestController
@RequestMapping("/api/v1/ops")
@PreAuthorize("hasRole('SUPERVISOR')")
class OpsAdminController {

    record StatusBody(@NotBlank String status) {
    }

    record CreateUserBody(@NotBlank @Email String email, @NotNull Role role, @Nullable UUID billerId,
            @NotBlank String initialPassword) {
    }

    private final BillerAdmin billers;
    private final UserAdmin users;

    OpsAdminController(BillerAdmin billers, UserAdmin users) {
        this.billers = billers;
        this.users = users;
    }

    @GetMapping("/billers")
    @PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")   // operators may see biller health (FR-OP-6)
    Map<String, List<BillerAdmin.BillerView>> billers() {
        return Map.of("items", billers.all());
    }

    @PatchMapping("/billers/{id}")
    BillerAdmin.BillerView setBillerStatus(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody StatusBody body) {
        return billers.setStatus(id, body.status(), caller.getSubject(), "SUPERVISOR", request.getRemoteAddr());
    }

    @GetMapping("/users")
    Map<String, List<UserAdmin.UserView>> users(@RequestParam(required = false) @Nullable String email,
            @RequestParam(required = false) @Nullable Role role, @RequestParam(defaultValue = "50") int limit) {
        return Map.of("items", users.search(email, role, limit));
    }

    @PostMapping("/users")
    ResponseEntity<UserAdmin.UserView> createUser(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @Valid @RequestBody CreateUserBody body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(users.create(body.email(), body.role(), body.billerId(),
                body.initialPassword(), caller.getSubject(), request.getRemoteAddr()));
    }

    @PatchMapping("/users/{id}")
    UserAdmin.UserView setUserStatus(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody StatusBody body) {
        return users.setStatus(id, body.status(), caller.getSubject(), request.getRemoteAddr());
    }
}
