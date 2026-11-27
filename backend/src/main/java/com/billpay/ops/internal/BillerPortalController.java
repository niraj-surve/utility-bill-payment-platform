package com.billpay.ops.internal;

import com.billpay.ledger.Ledger;
import com.billpay.payments.PaymentQueries;
import com.billpay.payments.PaymentState;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The biller portal (/api/v1/biller): a biller user sees only their own biller's payments and
 * settlements. The biller always comes from the signed token, never from the request (FR-ID-5).
 */
@RestController
@RequestMapping("/api/v1/biller")
@PreAuthorize("hasRole('BILLER_USER')")
class BillerPortalController {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    record BillerPayment(UUID id, PaymentState state, String amount, Instant createdAt) {
    }

    record SettlementDay(LocalDate date, int payments, String amount) {
    }

    record Settlements(List<SettlementDay> days, String total) {
    }

    private final PaymentQueries payments;
    private final Ledger ledger;

    BillerPortalController(PaymentQueries payments, Ledger ledger) {
        this.payments = payments;
        this.ledger = ledger;
    }

    @GetMapping("/payments")
    Map<String, List<BillerPayment>> payments(@AuthenticationPrincipal Jwt caller,
            @RequestParam(required = false) @Nullable LocalDate from, @RequestParam(required = false) @Nullable LocalDate to,
            @RequestParam(required = false) @Nullable PaymentState state) {
        return Map.of("items", payments.search(new PaymentQueries.Filter(state, null, billerOf(caller), from, to, null, null, 200)).stream()
                .map(p -> new BillerPayment(p.id(), p.state(), p.amount().toPlainString(), p.createdAt())).toList());
    }

    /** Totals owed per day, from the BILLER_PAYABLE ledger account. Accept: text/csv downloads the report. */
    @GetMapping(value = "/settlements", produces = MediaType.APPLICATION_JSON_VALUE)
    Settlements settlements(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) @Nullable LocalDate from,
            @RequestParam(required = false) @Nullable LocalDate to) {
        return compute(billerOf(caller), from, to);
    }

    @GetMapping(value = "/settlements", produces = "text/csv")
    ResponseEntity<String> settlementsCsv(@AuthenticationPrincipal Jwt caller, @RequestParam(required = false) @Nullable LocalDate from,
            @RequestParam(required = false) @Nullable LocalDate to) {
        Settlements s = compute(billerOf(caller), from, to);
        StringBuilder csv = new StringBuilder("date,payments,amount_inr\n");
        s.days().forEach(d -> csv.append(d.date()).append(',').append(d.payments()).append(',').append(d.amount()).append('\n'));
        csv.append("total,,").append(s.total()).append('\n');
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("settlements.csv").build().toString())
                .body(csv.toString());
    }

    private Settlements compute(UUID billerId, LocalDate from, LocalDate to) {
        LocalDate start = from == null ? LocalDate.now(INDIA).minusDays(30) : from;
        LocalDate end = to == null ? LocalDate.now(INDIA) : to;
        Set<UUID> mine = payments.search(new PaymentQueries.Filter(null, null, billerId, start, end.plusDays(1), null, null, 200))
                .stream().map(PaymentQueries.Summary::id).collect(Collectors.toSet());
        TreeMap<LocalDate, BigDecimal> perDay = new TreeMap<>();
        TreeMap<LocalDate, Integer> countPerDay = new TreeMap<>();
        for (Ledger.Movement m : ledger.movements(Ledger.Account.BILLER_PAYABLE, start.atStartOfDay(INDIA).toInstant(),
                end.plusDays(1).atStartOfDay(INDIA).toInstant())) {
            if (!mine.contains(m.paymentId()) || m.side() != Ledger.Side.CREDIT) {
                continue;
            }
            LocalDate day = m.at().atZone(INDIA).toLocalDate();
            perDay.merge(day, m.amount(), BigDecimal::add);
            countPerDay.merge(day, 1, Integer::sum);
        }
        List<SettlementDay> days = perDay.entrySet().stream()
                .map(e -> new SettlementDay(e.getKey(), countPerDay.get(e.getKey()), e.getValue().toPlainString())).toList();
        BigDecimal total = perDay.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
        return new Settlements(days, total.toPlainString());
    }

    private static UUID billerOf(Jwt caller) {
        return UUID.fromString(caller.getClaimAsString("biller_id"));
    }
}
