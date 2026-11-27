package com.billpay.payments.internal;

import com.billpay.gateway.GatewayClient;
import com.billpay.payments.PaymentState;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The customer's payments: start, follow, list. */
@RestController
@RequestMapping("/api/v1/payments")
@PreAuthorize("hasRole('CUSTOMER')")
class PaymentController {

    private final PaymentService service;
    private final PaymentRepository payments;
    private final GatewayOrderRepository orders;
    private final ReceiptRepository receipts;
    private final GatewayClient gateway;

    PaymentController(PaymentService service, PaymentRepository payments, GatewayOrderRepository orders,
            ReceiptRepository receipts, GatewayClient gateway) {
        this.service = service;
        this.payments = payments;
        this.orders = orders;
        this.receipts = receipts;
        this.gateway = gateway;
    }

    record StartRequest(@NotNull UUID billId, @NotBlank String amount, @Nullable String method) {
    }

    record CheckoutResultRequest(@NotBlank String razorpayPaymentId, @NotBlank String razorpayOrderId,
            @NotBlank String razorpaySignature) {
    }

    record Checkout(String keyId, String orderId, long amountPaise) {
    }

    record TimelineEntry(PaymentState state, String displayStatus, Instant at) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PaymentView(UUID id, PaymentState state, String displayStatus, String amount, String fee, String total,
            String currency, UUID billId, UUID billerId, @Nullable Checkout checkout, @Nullable String receiptUrl,
            @Nullable String receiptNumber, Instant createdAt, @Nullable List<TimelineEntry> timeline) {
    }

    record PaymentPage(List<PaymentView> items, @Nullable String nextCursor) {
    }

    /** POST /payments: 201 for a new payment; 200 with Idempotent-Replayed: true for a repeat. */
    @PostMapping
    ResponseEntity<PaymentView> start(@AuthenticationPrincipal Jwt caller,
            @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody StartRequest request) {
        PaymentService.Started started = service.start(userId(caller), idempotencyKey, request.billId(), request.amount());
        PaymentView view = view(started.payment(), true);
        if (started.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(view);
        }
        return ResponseEntity.created(URI.create("/api/v1/payments/" + view.id())).body(view);
    }

    /** GET /payments/{id}: polled by the status screen until a final state. */
    @GetMapping("/{id}")
    PaymentView get(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        return view(owned(caller, id), true);
    }

    /**
     * POST /payments/{id}/checkout-result: the browser reports what checkout said. The signature
     * is checked, but this never moves the payment: only the signed webhook does (Architecture:
     * "the webhook is the source of truth"). It just lets the screen show "confirming".
     */
    @PostMapping("/{id}/checkout-result")
    ResponseEntity<PaymentView> checkoutResult(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id,
            @Valid @RequestBody CheckoutResultRequest request) {
        PaymentRepository.Payment payment = owned(caller, id);
        GatewayOrderRepository.GatewayOrder order = orders.findByPayment(id).orElseThrow(() -> notFound());
        if (!order.razorpayOrderId().equals(request.razorpayOrderId())
                || !gateway.verifyCheckoutSignature(request.razorpayOrderId(), request.razorpayPaymentId(), request.razorpaySignature())) {
            throw ApiException.invalidField("razorpay_signature", "The checkout result could not be verified.");
        }
        orders.recordCheckoutPayment(id, request.razorpayPaymentId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(view(payment, true));
    }

    /** GET /payments: history, newest first, cursor-paged (?limit=20&cursor=...). */
    @GetMapping
    PaymentPage list(@AuthenticationPrincipal Jwt caller,
            @RequestParam(required = false) @Nullable PaymentState state,
            @RequestParam(required = false) @Nullable LocalDate from,
            @RequestParam(required = false) @Nullable LocalDate to,
            @RequestParam(name = "biller_id", required = false) @Nullable UUID billerId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) @Nullable String cursor) {
        int size = Math.clamp(limit, 1, 100);
        Instant cursorAt = null;
        UUID cursorId = null;
        if (cursor != null) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|");
                cursorAt = Instant.parse(parts[0]);
                cursorId = UUID.fromString(parts[1]);
            } catch (RuntimeException e) {
                throw ApiException.invalidField("cursor", "Invalid cursor.");
            }
        }
        List<PaymentRepository.Payment> page = payments.page(userId(caller), state,
                from == null ? null : from.atStartOfDay(PaymentRules.INDIA).toInstant(),
                to == null ? null : to.plusDays(1).atStartOfDay(PaymentRules.INDIA).toInstant(),
                billerId, cursorAt, cursorId, size + 1);
        boolean more = page.size() > size;
        List<PaymentRepository.Payment> items = more ? page.subList(0, size) : page;
        String next = null;
        if (more) {
            PaymentRepository.Payment last = items.getLast();
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    (last.createdAt().atOffset(ZoneOffset.UTC).toInstant() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        return new PaymentPage(items.stream().map(p -> view(p, false)).toList(), next);
    }

    private PaymentView view(PaymentRepository.Payment p, boolean detail) {
        Checkout checkout = null;
        if (p.state() == PaymentState.INITIATED) {
            checkout = orders.findByPayment(p.id())
                    .map(o -> new Checkout(gateway.keyId(), o.razorpayOrderId(), o.amountPaise())).orElse(null);
        }
        var receipt = p.state() == PaymentState.COMPLETED ? receipts.findByPayment(p.id()).orElse(null) : null;
        List<TimelineEntry> timeline = detail
                ? payments.history(p.id()).stream()
                        .map(h -> new TimelineEntry(h.toState(), h.toState().displayStatus(), h.at())).toList()
                : null;
        return new PaymentView(p.id(), p.state(), p.state().displayStatus(), p.amount().toPlainString(),
                p.fee().toPlainString(), p.total().toPlainString(), "INR", p.billId(), p.billerId(), checkout,
                receipt == null ? null : "/api/v1/payments/" + p.id() + "/receipt",
                receipt == null ? null : receipt.receiptNumber(), p.createdAt(), timeline);
    }

    private PaymentRepository.Payment owned(Jwt caller, UUID id) {
        return payments.findOwned(id, userId(caller)).orElseThrow(PaymentController::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND, "No such payment.");
    }

    private static UUID userId(Jwt caller) {
        return UUID.fromString(caller.getSubject());
    }
}
