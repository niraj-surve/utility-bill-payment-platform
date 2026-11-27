package com.billpay.ops.internal;

import com.billpay.billers.BillerService;
import com.billpay.identity.UserDirectory;
import com.billpay.ledger.Ledger;
import com.billpay.payments.PaymentOperations;
import com.billpay.payments.PaymentQueries;
import com.billpay.payments.PaymentState;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** /api/v1/ops/payments: search, the full picture of one payment, and the actions on it. */
@RestController
@RequestMapping("/api/v1/ops")
@PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
class OpsPaymentController {

    record PaymentRow(UUID id, PaymentState state, String displayStatus, String amount, String fee, String total,
            String userEmail, String billerName, Instant createdAt, Instant stateEnteredAt) {
    }

    record LedgerRow(long entryNo, String kind, String account, String side, String amount, Instant at) {
    }

    record PaymentDetail(PaymentRow payment, UUID userId, UUID billId, List<PaymentQueries.TimelineEntry> timeline,
            String razorpayOrderId, String razorpayPaymentId, List<PaymentQueries.GatewayEvent> gatewayEvents,
            List<LedgerRow> ledger, PaymentQueries.Refund refund, String receiptNumber) {
    }

    record RefundBody(@NotBlank String reason) {
    }

    record ApprovalBody(@NotNull PaymentOperations.RefundDecision decision, @Nullable String note) {
    }

    record ResolveBody(@NotNull PaymentOperations.Resolution outcome, @NotBlank String note) {
    }

    private final PaymentQueries queries;
    private final PaymentOperations operations;
    private final Ledger ledger;
    private final UserDirectory users;
    private final BillerService billers;

    OpsPaymentController(PaymentQueries queries, PaymentOperations operations, Ledger ledger, UserDirectory users,
            BillerService billers) {
        this.queries = queries;
        this.operations = operations;
        this.ledger = ledger;
        this.users = users;
        this.billers = billers;
    }

    @GetMapping("/payments")
    Map<String, List<PaymentRow>> search(@RequestParam(required = false) @Nullable PaymentState state,
            @RequestParam(name = "user_email", required = false) @Nullable String userEmail,
            @RequestParam(name = "biller_id", required = false) @Nullable UUID billerId,
            @RequestParam(required = false) @Nullable LocalDate from, @RequestParam(required = false) @Nullable LocalDate to,
            @RequestParam(name = "amount_min", required = false) @Nullable BigDecimal amountMin,
            @RequestParam(name = "amount_max", required = false) @Nullable BigDecimal amountMax,
            @RequestParam(defaultValue = "50") int limit) {
        UUID userId = null;
        if (userEmail != null && !userEmail.isBlank()) {
            userId = users.findIdByEmail(userEmail.strip()).orElse(null);
            if (userId == null) {
                return Map.of("items", List.of());
            }
        }
        return Map.of("items", queries.search(new PaymentQueries.Filter(state, userId, billerId, from, to, amountMin, amountMax, limit))
                .stream().map(this::row).toList());
    }

    @GetMapping("/payments/{id}")
    PaymentDetail detail(@PathVariable UUID id) {
        PaymentQueries.Detail d = queries.detail(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such payment."));
        List<LedgerRow> entries = ledger.entriesFor(id).stream()
                .map(e -> new LedgerRow(e.entryNo(), e.kind().name(), e.account().name(), e.side().name(), e.amount().toPlainString(), e.at()))
                .toList();
        return new PaymentDetail(row(d.payment()), d.payment().userId(), d.payment().billId(), d.timeline(), d.razorpayOrderId(),
                d.razorpayPaymentId(), d.gatewayEvents(), entries, d.refund().orElse(null), d.receiptNumber().orElse(null));
    }

    /** Schedules an immediate status check (or biller payment retry); 202. */
    @PostMapping("/payments/{id}/recheck")
    ResponseEntity<Void> recheck(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id) {
        operations.recheck(id, Actors.of(caller, request));
        return ResponseEntity.accepted().build();
    }

    /** Above ₹5,000 the refund waits for a second operator (202, awaiting_approval: true). */
    @PostMapping("/payments/{id}/refunds")
    ResponseEntity<PaymentOperations.RefundRequest> refund(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @PathVariable UUID id, @Valid @RequestBody RefundBody body) {
        if (idempotencyKey == null || idempotencyKey.length() < 8) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED, "Send an Idempotency-Key header with every refund.");
        }
        return ResponseEntity.accepted().body(operations.requestRefund(id, Actors.of(caller, request), body.reason()));
    }

    @PostMapping("/refunds/{id}/approval")
    ResponseEntity<Void> approve(@AuthenticationPrincipal Jwt caller, HttpServletRequest request, @PathVariable UUID id,
            @Valid @RequestBody ApprovalBody body) {
        operations.decideRefund(id, Actors.of(caller, request), body.decision(), body.note());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/payments/{id}/resolve")
    @PreAuthorize("hasRole('SUPERVISOR')")
    ResponseEntity<PaymentOperations.RefundRequest> resolve(@AuthenticationPrincipal Jwt caller, HttpServletRequest request,
            @PathVariable UUID id, @Valid @RequestBody ResolveBody body) {
        PaymentOperations.RefundRequest refund = operations.resolve(id, Actors.of(caller, request), body.outcome(), body.note());
        return refund == null ? ResponseEntity.noContent().build() : ResponseEntity.accepted().body(refund);
    }

    private PaymentRow row(PaymentQueries.Summary s) {
        return new PaymentRow(s.id(), s.state(), s.state().displayStatus(), s.amount().toPlainString(), s.fee().toPlainString(),
                s.amount().add(s.fee()).toPlainString(), users.contact(s.userId()).map(UserDirectory.Contact::email).orElse(null),
                billers.name(s.billerId()), s.createdAt(), s.stateEnteredAt());
    }
}
