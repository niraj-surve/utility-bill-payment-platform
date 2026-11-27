package com.billpay.payments.internal;

import com.billpay.billing.PayableBills;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** GET /bills/{id}/quote: what paying this bill will cost, shown before the customer confirms. */
@RestController
@PreAuthorize("hasRole('CUSTOMER')")
class QuoteController {

    /** Money as strings with two decimals: "1845.00", "18.45", "1863.45". */
    record QuoteView(UUID billId, String amount, String fee, String total, String currency) {
    }

    private final PayableBills bills;
    private final PaymentRules rules;

    QuoteController(PayableBills bills, PaymentRules rules) {
        this.bills = bills;
        this.rules = rules;
    }

    @GetMapping("/api/v1/bills/{billId}/quote")
    QuoteView quote(@AuthenticationPrincipal Jwt caller, @PathVariable UUID billId) {
        UUID userId = UUID.fromString(caller.getSubject());
        PayableBills.PayableBill bill = bills.findOwned(userId, billId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such bill."));
        PaymentRules.Quote quote = rules.check(userId, bill);
        return new QuoteView(billId, quote.amount().toPlainString(), quote.fee().toPlainString(),
                quote.total().toPlainString(), "INR");
    }
}
