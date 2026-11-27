package com.billpay.payments.internal;

import com.billpay.billers.BillerService;
import com.billpay.billing.PayableBills;
import com.billpay.payments.PaymentState;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** GET /payments/{id}/receipt: JSON by default, a printable PDF with Accept: application/pdf. 409 until COMPLETED. */
@RestController
@PreAuthorize("hasRole('CUSTOMER')")
class ReceiptController {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);

    record ReceiptView(String receiptNumber, UUID paymentId, String billerName, String consumerNumberMasked,
            String billRef, String amount, String fee, String total, String currency, String billerReceipt, Instant paidAt) {
    }

    private final PaymentRepository payments;
    private final ReceiptRepository receipts;
    private final PayableBills bills;
    private final BillerService billers;

    ReceiptController(PaymentRepository payments, ReceiptRepository receipts, PayableBills bills, BillerService billers) {
        this.payments = payments;
        this.receipts = receipts;
        this.bills = bills;
        this.billers = billers;
    }

    @GetMapping(value = "/api/v1/payments/{id}/receipt", produces = MediaType.APPLICATION_JSON_VALUE)
    ReceiptView json(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        return receipt(caller, id);
    }

    @GetMapping(value = "/api/v1/payments/{id}/receipt", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        ReceiptView r = receipt(caller, id);
        String paidAt = WHEN.format(r.paidAt().atZone(ZoneId.of("Asia/Kolkata"))).replace("AM", "am").replace("PM", "pm");
        List<SimplePdf.Line> lines = new ArrayList<>();
        float y = 780;
        lines.add(new SimplePdf.Line(56, y, 22, true, "BillPay"));
        lines.add(new SimplePdf.Line(56, y -= 26, 14, false, "Payment receipt"));
        lines.add(new SimplePdf.Line(56, y -= 18, 9, false, "Simulation: no real money was moved."));
        y -= 30;
        String[][] rows = {
                {"Receipt number", r.receiptNumber()},
                {"Paid on", paidAt + " (India time)"},
                {"Biller", r.billerName()},
                {"Consumer number", r.consumerNumberMasked().replace("••••", "XXXX")},
                {"Bill", r.billRef()},
                {"Bill amount", "Rs. " + r.amount()},
                {"Convenience fee (1%)", "Rs. " + r.fee()},
                {"Total paid", "Rs. " + r.total()},
                {"Biller confirmation", r.billerReceipt()},
                {"Payment reference", r.paymentId().toString()},
                {"Status", "Paid"},
        };
        for (String[] row : rows) {
            boolean total = row[0].equals("Total paid");
            lines.add(new SimplePdf.Line(56, y, 11, total, row[0]));
            lines.add(new SimplePdf.Line(240, y, 11, true, row[1]));
            y -= 22;
        }
        lines.add(new SimplePdf.Line(56, y - 20, 9, false, "Keep this receipt. Quote the payment reference if you contact us."));

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("receipt-" + r.receiptNumber() + ".pdf").build().toString())
                .body(SimplePdf.render(lines));
    }

    private ReceiptView receipt(Jwt caller, UUID id) {
        PaymentRepository.Payment payment = payments.findOwned(id, UUID.fromString(caller.getSubject()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such payment."));
        if (payment.state() != PaymentState.COMPLETED) {
            throw new ApiException(ErrorCode.RECEIPT_NOT_READY, "The receipt is ready once the payment is complete.");
        }
        ReceiptRepository.Receipt receipt = receipts.findByPayment(id).orElseThrow();
        PayableBills.PayableBill bill = bills.findById(payment.billId()).orElseThrow();
        String number = bill.consumerNumber();
        return new ReceiptView(receipt.receiptNumber(), id, billers.name(payment.billerId()),
                "••••" + number.substring(Math.max(0, number.length() - 4)), bill.billRef(),
                payment.amount().toPlainString(), payment.fee().toPlainString(), payment.total().toPlainString(), "INR",
                receipt.billerReceipt(), receipt.issuedAt());
    }
}
