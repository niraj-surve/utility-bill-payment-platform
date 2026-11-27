package com.billpay.payments.internal;

import com.billpay.audit.Audit;
import com.billpay.billers.BillerService;
import com.billpay.billing.PayableBills;
import com.billpay.gateway.GatewayClient;
import com.billpay.payments.PaymentState;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import com.billpay.shared.RateLimiter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Starting a payment (POST /payments): idempotent, checked, and never charging for a biller known to be down. */
@Service
class PaymentService {

    /** Security Design: 10 payment starts per user per minute. */
    static final int STARTS_PER_MINUTE = 10;

    record Started(PaymentRepository.Payment payment, GatewayOrderRepository.GatewayOrder order, boolean replayed) {
    }

    private final PaymentRepository payments;
    private final GatewayOrderRepository orders;
    private final PayableBills bills;
    private final BillerService billers;
    private final GatewayClient gateway;
    private final PaymentRules rules;
    private final PaymentStateMachine machine;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate transaction;
    private final Audit audit;
    private final Clock clock;

    PaymentService(PaymentRepository payments, GatewayOrderRepository orders, PayableBills bills, BillerService billers,
            GatewayClient gateway, PaymentRules rules, PaymentStateMachine machine, RateLimiter rateLimiter,
            TransactionTemplate transaction, Audit audit, Clock clock) {
        this.payments = payments;
        this.orders = orders;
        this.bills = bills;
        this.billers = billers;
        this.gateway = gateway;
        this.rules = rules;
        this.machine = machine;
        this.rateLimiter = rateLimiter;
        this.transaction = transaction;
        this.audit = audit;
        this.clock = clock;
    }

    Started start(UUID userId, String idempotencyKey, UUID billId, String amountText) {
        if (idempotencyKey == null || idempotencyKey.length() < 8 || idempotencyKey.length() > 64) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "Send an Idempotency-Key header of 8 to 64 characters with every payment.");
        }
        BigDecimal amount = parseMoney(amountText);
        String requestHash = hash(billId + "|" + amount.toPlainString());

        // 1. The same key again: the same request gets the original answer; a different one is refused.
        var existing = payments.findByIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        RateLimiter.Result limit = rateLimiter.hit("billpay:payments:start:" + userId, STARTS_PER_MINUTE, Duration.ofMinutes(1));
        if (!limit.allowed()) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "Too many payments started in a short time. Please wait a moment.",
                    List.of(), Map.of(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(limit.retryAfter())));
        }

        // 2. The bill and the money rules.
        PayableBills.PayableBill bill = bills.findOwned(userId, billId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such bill."));
        if (amount.compareTo(bill.amount()) != 0) {
            throw new ApiException(ErrorCode.AMOUNT_NOT_BILL_AMOUNT,
                    "The amount must be the full bill amount of ₹" + bill.amount().toPlainString() + ". Partial payments are not allowed.");
        }
        PaymentRules.Quote quote = rules.check(userId, bill);

        // 3. Never take money for a biller we already know is down.
        if (!billers.isAvailable(bill.billerId())) {
            throw new ApiException(ErrorCode.BILLER_UNAVAILABLE,
                    "Your biller is not responding right now, so no payment was started. Please try again in a few minutes.");
        }

        // 4. Save the payment, then ask Razorpay for an order outside the transaction.
        UUID paymentId = Ids.newId();
        Instant now = clock.instant();
        PaymentRepository.Payment payment = new PaymentRepository.Payment(paymentId, userId, billId, bill.billerId(),
                quote.amount(), quote.fee(), PaymentState.INITIATED, idempotencyKey, requestHash, now, 0, now);
        try {
            transaction.executeWithoutResult(status -> {
                payments.insert(payment);
                payments.insertHistory(paymentId, null, PaymentState.INITIATED, "Payment started", userId.toString(), now);
                audit.record(new Audit.Actor(userId.toString(), "CUSTOMER", null), "PAYMENT_STARTED", "PAYMENT",
                        paymentId.toString(), Map.of("after", "INITIATED", "bill_id", billId.toString(),
                                "amount", quote.amount().toPlainString(), "fee", quote.fee().toPlainString()));
            });
        } catch (DuplicateKeyException race) {
            // Either the same key arrived twice at once, or another payment for this bill won the race.
            var winner = payments.findByIdempotencyKey(userId, idempotencyKey);
            if (winner.isPresent()) {
                return replay(winner.get(), requestHash);
            }
            throw new ApiException(ErrorCode.BILL_ALREADY_PAID, "A payment for this bill is already in progress.");
        }

        GatewayClient.GatewayOrder order;
        try {
            order = gateway.createOrder(paymentId, quote.total());
        } catch (GatewayClient.GatewayUnavailableException e) {
            machine.move(paymentId, PaymentState.INITIATED, PaymentState.FAILED, "Gateway order could not be created", "SYSTEM");
            throw new ApiException(ErrorCode.GATEWAY_UNAVAILABLE,
                    "We could not reach our payment partner. You were not charged. Please try again.");
        }
        orders.insert(paymentId, order.orderId(), order.amountPaise());
        return new Started(payments.findById(paymentId).orElseThrow(), orders.findByPayment(paymentId).orElseThrow(), false);
    }

    private Started replay(PaymentRepository.Payment payment, String requestHash) {
        if (!payment.requestHash().equals(requestHash)) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different payment.");
        }
        return new Started(payment, orders.findByPayment(payment.id()).orElse(null), true);
    }

    /** API money rule: a decimal string with at most two decimals; more is rejected, never rounded. */
    static BigDecimal parseMoney(String text) {
        try {
            BigDecimal value = new BigDecimal(text);
            if (value.scale() > 2 || value.signum() <= 0) {
                throw new NumberFormatException();
            }
            return value.setScale(2);
        } catch (NumberFormatException | NullPointerException e) {
            throw ApiException.invalidField("amount", "Use rupees with up to two decimals, like \"1845.00\".");
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
