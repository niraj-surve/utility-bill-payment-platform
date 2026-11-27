package com.billpay.billing.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** FR-BL-2 and FR-BL-3: linking a customer's account at a biller. */
@Service
class BillerAccountService {

    private final BillerAccountRepository accounts;
    private final BillRepository bills;
    private final BillerService billers;
    private final ConsumerNumbers consumerNumbers;
    private final TransactionTemplate transaction;
    private final BillFreshness freshness;
    private final BillingEvents events;
    private final Clock clock;

    BillerAccountService(BillerAccountRepository accounts, BillRepository bills, BillerService billers,
            ConsumerNumbers consumerNumbers, TransactionTemplate transaction, BillFreshness freshness,
            BillingEvents events, Clock clock) {
        this.accounts = accounts;
        this.bills = bills;
        this.billers = billers;
        this.consumerNumbers = consumerNumbers;
        this.transaction = transaction;
        this.freshness = freshness;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Links an account only after the biller confirms the consumer number exists. The biller is
     * asked before any database transaction starts (ADR-009), so a slow biller never holds a
     * database connection or lock. The bill it returned is saved with the account.
     */
    BillerAccountRepository.BillerAccount link(UUID userId, UUID billerId, String rawNumber, String nickname) {
        String number = ConsumerNumbers.normalise(rawNumber);
        String hash = consumerNumbers.hash(number);
        if (accounts.exists(userId, billerId, hash)) {
            throw alreadyLinked();
        }

        BillFetchResult answer = billers.fetchBill(billerId, number);
        BillFetchResult.Found found = switch (answer) {
            case BillFetchResult.Found f -> f;
            case BillFetchResult.ConsumerNotFound ignored -> throw new ApiException(ErrorCode.CONSUMER_NOT_FOUND,
                    "The biller does not recognise this consumer number. Check it on your paper bill.");
            case BillFetchResult.Unavailable ignored -> throw new ApiException(ErrorCode.BILLER_UNAVAILABLE,
                    "This biller is temporarily unavailable. Please try again in a few minutes.");
            case BillFetchResult.UnknownBiller ignored -> throw ApiException.invalidField("biller_id", "No such biller.");
        };

        UUID id = Ids.newId();
        try {
            transaction.executeWithoutResult(status -> {
                accounts.insert(id, userId, billerId, consumerNumbers.encrypt(number), hash, blankToNull(nickname));
                events.billFetched(bills.upsert(id, found.bill(), clock.instant()));
            });
        } catch (DuplicateKeyException race) {
            throw alreadyLinked();   // linked twice at the same moment: the unique constraint decided
        }
        freshness.markFetched(id);   // the bill was fetched just now: no need to ask again for 5 minutes
        return accounts.findOwned(id, userId).orElseThrow();
    }

    List<BillerAccountRepository.BillerAccount> list(UUID userId) {
        return accounts.findByUser(userId);
    }

    private static ApiException alreadyLinked() {
        return new ApiException(ErrorCode.ACCOUNT_ALREADY_LINKED, "You have already linked this account.");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
