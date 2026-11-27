package com.billpay.billing.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A customer's linked accounts at billers. The user always comes from the token (FR-ID-4). */
@RestController
@RequestMapping("/api/v1/biller-accounts")
@PreAuthorize("hasRole('CUSTOMER')")
class BillerAccountController {

    private final BillerAccountService service;
    private final ConsumerNumbers consumerNumbers;

    BillerAccountController(BillerAccountService service, ConsumerNumbers consumerNumbers) {
        this.service = service;
        this.consumerNumbers = consumerNumbers;
    }

    record LinkRequest(
            @NotNull UUID billerId,
            @NotNull @Pattern(regexp = "[A-Za-z0-9 -]{4,30}", message = "must be 4 to 30 letters or digits")
            String consumerNumber,
            @Size(max = 40) String nickname) {
    }

    /** The consumer number is never returned in full: only its last four characters. */
    record AccountView(UUID id, UUID billerId, String consumerNumberMasked, String nickname, Instant createdAt) {
    }

    record AccountList(List<AccountView> items) {
    }

    /** POST /biller-accounts: 201 once the biller has confirmed the consumer number. */
    @PostMapping
    ResponseEntity<AccountView> link(@AuthenticationPrincipal Jwt caller, @Valid @RequestBody LinkRequest request) {
        BillerAccountRepository.BillerAccount account = service.link(userId(caller), request.billerId(),
                request.consumerNumber(), request.nickname());
        return ResponseEntity.created(URI.create("/api/v1/biller-accounts/" + account.id())).body(view(account));
    }

    @GetMapping
    AccountList list(@AuthenticationPrincipal Jwt caller) {
        return new AccountList(service.list(userId(caller)).stream().map(this::view).toList());
    }

    private AccountView view(BillerAccountRepository.BillerAccount account) {
        String masked = ConsumerNumbers.mask(consumerNumbers.decrypt(account.consumerNumberEnc()));
        return new AccountView(account.id(), account.billerId(), masked, account.nickname(), account.createdAt());
    }

    static UUID userId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }
}
