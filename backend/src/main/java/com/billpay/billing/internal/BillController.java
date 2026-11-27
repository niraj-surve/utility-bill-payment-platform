package com.billpay.billing.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A linked account's bills. */
@RestController
@RequestMapping("/api/v1/biller-accounts/{accountId}/bills")
@PreAuthorize("hasRole('CUSTOMER')")
class BillController {

    private final BillService service;

    BillController(BillService service) {
        this.service = service;
    }

    /** Money goes out as a string with exactly two decimals ("1845.00"), so no client parses it as a float. */
    record BillView(UUID id, String billRef, String amount, String currency, LocalDate billDate, LocalDate dueDate,
            String status, boolean payable, Instant fetchedAt) {

        static BillView of(BillRepository.Bill bill) {
            return new BillView(bill.id(), bill.billRef(), bill.amount().toPlainString(), bill.currency(),
                    bill.billDate(), bill.dueDate(), bill.status(), bill.payable(), bill.fetchedAt());
        }
    }

    record BillsView(List<BillView> items, BillService.BillerStatus billerStatus, boolean fromCache) {

        static BillsView of(BillService.Bills bills) {
            return new BillsView(bills.items().stream().map(BillView::of).toList(), bills.billerStatus(), bills.fromCache());
        }
    }

    /** GET /biller-accounts/{id}/bills: cached for 5 minutes. */
    @GetMapping
    BillsView bills(@AuthenticationPrincipal Jwt caller, @PathVariable UUID accountId) {
        return BillsView.of(service.bills(BillerAccountController.userId(caller), accountId));
    }

    /** POST /biller-accounts/{id}/bills/refresh: skips the cache; 503 BILLER_UNAVAILABLE if the biller cannot answer. */
    @PostMapping("/refresh")
    BillsView refresh(@AuthenticationPrincipal Jwt caller, @PathVariable UUID accountId) {
        return BillsView.of(service.refresh(BillerAccountController.userId(caller), accountId));
    }
}
