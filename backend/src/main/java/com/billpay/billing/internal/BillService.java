package com.billpay.billing.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** FR-BF-1 to FR-BF-3: a linked account's bills, fresh from the biller at most every 5 minutes. */
@Service
class BillService {

    /** Proposed value: a customer may force a refresh of one account 5 times a minute (NFR-10). */
    static final int REFRESHES_PER_MINUTE = 5;

    enum BillerStatus { AVAILABLE, UNAVAILABLE }

    record Bills(List<BillRepository.Bill> items, BillerStatus billerStatus, boolean fromCache) {
    }

    private final BillerAccountRepository accounts;
    private final BillRepository bills;
    private final BillerService billers;
    private final ConsumerNumbers consumerNumbers;
    private final BillFreshness freshness;
    private final RateLimiter rateLimiter;
    private final BillingEvents events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    BillService(BillerAccountRepository accounts, BillRepository bills, BillerService billers,
            ConsumerNumbers consumerNumbers, BillFreshness freshness, RateLimiter rateLimiter, BillingEvents events,
            TransactionTemplate transaction, Clock clock) {
        this.accounts = accounts;
        this.bills = bills;
        this.billers = billers;
        this.consumerNumbers = consumerNumbers;
        this.freshness = freshness;
        this.rateLimiter = rateLimiter;
        this.events = events;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * GET: served from the database when fetched within 5 minutes. Otherwise the biller is asked;
     * if it is unavailable, the saved bills are still returned, marked UNAVAILABLE (FR-BF-3).
     */
    Bills bills(UUID userId, UUID accountId) {
        BillerAccountRepository.BillerAccount account = owned(userId, accountId);
        if (freshness.isFresh(account.id())) {
            return new Bills(bills.findByAccount(account.id()), BillerStatus.AVAILABLE, true);
        }
        BillFetchResult answer = fetchAndSave(account);
        BillerStatus status = answer instanceof BillFetchResult.Unavailable || answer instanceof BillFetchResult.UnknownBiller
                ? BillerStatus.UNAVAILABLE : BillerStatus.AVAILABLE;
        return new Bills(bills.findByAccount(account.id()), status, false);
    }

    /** POST refresh: always asks the biller; 503 when it cannot answer. */
    Bills refresh(UUID userId, UUID accountId) {
        BillerAccountRepository.BillerAccount account = owned(userId, accountId);
        RateLimiter.Result limit = rateLimiter.hit("billpay:bills:refresh:" + account.id(),
                REFRESHES_PER_MINUTE, Duration.ofMinutes(1));
        if (!limit.allowed()) {
            throw new ApiException(ErrorCode.RATE_LIMITED, "You refreshed this bill very recently. Try again shortly.",
                    List.of(), Map.of(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(limit.retryAfter())));
        }
        return switch (fetchAndSave(account)) {
            case BillFetchResult.Found ignored -> new Bills(bills.findByAccount(account.id()), BillerStatus.AVAILABLE, false);
            case BillFetchResult.ConsumerNotFound ignored -> throw new ApiException(ErrorCode.CONSUMER_NOT_FOUND,
                    "The biller no longer recognises this consumer number.");
            case BillFetchResult.Unavailable ignored -> throw billerUnavailable();
            case BillFetchResult.UnknownBiller ignored -> throw billerUnavailable();
        };
    }

    /** The biller is called first, outside any transaction (ADR-009); then the bill is saved. */
    private BillFetchResult fetchAndSave(BillerAccountRepository.BillerAccount account) {
        String number = consumerNumbers.decrypt(account.consumerNumberEnc());
        BillFetchResult answer = billers.fetchBill(account.billerId(), number);
        if (answer instanceof BillFetchResult.Found found) {
            transaction.executeWithoutResult(status -> events.billFetched(bills.upsert(account.id(), found.bill(), clock.instant())));
            freshness.markFetched(account.id());
        }
        return answer;
    }

    /** Someone else's account gets the same 404 as a missing one, so ids reveal nothing (FR-ID-4). */
    private BillerAccountRepository.BillerAccount owned(UUID userId, UUID accountId) {
        return accounts.findOwned(accountId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such account."));
    }

    private static ApiException billerUnavailable() {
        return new ApiException(ErrorCode.BILLER_UNAVAILABLE,
                "This biller is temporarily unavailable. Your saved bills are still shown; try again in a few minutes.");
    }
}
