package com.billpay.payments.internal;

import com.billpay.billing.PayableBills;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The money rules of a payment, checked at quote time and again when the payment starts:
 * <ul>
 *   <li>fee: 1% of the bill amount, rounded half-up to the paisa;</li>
 *   <li>limits on the bill amount, before the fee: at least ₹1, at most ₹50,000, and no more than
 *       ₹1,00,000 a day across the customer's payments that did not fail (India day);</li>
 *   <li>the bill must be payable and not already paid or being paid.</li>
 * </ul>
 */
@Component
class PaymentRules {

    static final BigDecimal FEE_RATE = new BigDecimal("0.01");
    static final BigDecimal MIN_AMOUNT = new BigDecimal("1.00");
    static final BigDecimal MAX_AMOUNT = new BigDecimal("50000.00");
    static final BigDecimal DAILY_LIMIT = new BigDecimal("100000.00");
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    record Quote(BigDecimal amount, BigDecimal fee, BigDecimal total) {
    }

    private final PaymentRepository payments;
    private final Clock clock;

    PaymentRules(PaymentRepository payments, Clock clock) {
        this.payments = payments;
        this.clock = clock;
    }

    static BigDecimal feeFor(BigDecimal amount) {
        return amount.multiply(FEE_RATE).setScale(2, RoundingMode.HALF_UP);
    }

    /** Checks every rule for paying this bill now and returns the amounts; throws the matching error otherwise. */
    Quote check(UUID userId, PayableBills.PayableBill bill) {
        if (bill.status() == PayableBills.PayableBill.Status.PAID || payments.findLiveForBill(bill.id()).isPresent()) {
            throw new ApiException(ErrorCode.BILL_ALREADY_PAID, "This bill is already paid or a payment for it is in progress.");
        }
        if (!bill.payable()) {
            throw new ApiException(ErrorCode.BILL_NOT_PAYABLE, "Your biller is not accepting online payment for this bill.");
        }
        BigDecimal amount = bill.amount();
        if (amount.compareTo(MIN_AMOUNT) < 0 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw new ApiException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "Bills from ₹1 to ₹50,000 can be paid online. Please pay this one directly to your biller.");
        }
        Instant startOfToday = LocalDate.now(clock.withZone(INDIA)).atStartOfDay(INDIA).toInstant();
        if (payments.totalSince(userId, startOfToday).add(amount).compareTo(DAILY_LIMIT) > 0) {
            throw new ApiException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "This would take today's payments above ₹1,00,000. Please try again tomorrow.");
        }
        BigDecimal fee = feeFor(amount);
        return new Quote(amount, fee, amount.add(fee));
    }
}
