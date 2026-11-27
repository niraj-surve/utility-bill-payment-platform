package com.billpay.billers.internal;

import com.billpay.billers.BillerCategory;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** FR-BL-1: the billers a customer can pay, with category and status. */
@RestController
class BillerController {

    record BillerList(List<BillerRepository.Biller> items) {
    }

    private final BillerRepository billers;

    BillerController(BillerRepository billers) {
        this.billers = billers;
    }

    /**
     * GET /billers?category=ELECTRICITY. The list rarely changes, so the browser may reuse it for
     * 5 minutes ("cached" in the API Specification) instead of asking again on every screen.
     */
    @GetMapping("/api/v1/billers")
    @PreAuthorize("hasRole('CUSTOMER')")
    ResponseEntity<BillerList> list(@RequestParam(required = false) @Nullable BillerCategory category) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
                .body(new BillerList(billers.findAll(category)));
    }
}
