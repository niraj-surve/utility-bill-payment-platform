package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import com.billpay.billers.BillerService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Finds the biller, checks it is enabled, and calls its adapter through the BillerCallExecutor. */
@Service
class DefaultBillerService implements BillerService {

    private final BillerRepository billers;
    private final Map<String, BillerAdapter> adapters;
    private final BillerCallExecutor executor;

    DefaultBillerService(BillerRepository billers, List<BillerAdapter> adapters, BillerCallExecutor executor) {
        this.billers = billers;
        this.adapters = adapters.stream().collect(Collectors.toMap(BillerAdapter::code, Function.identity()));
        this.executor = executor;
    }

    @Override
    public BillFetchResult fetchBill(UUID billerId, String consumerNumber) {
        BillerRepository.Biller biller = billers.findById(billerId).orElse(null);
        if (biller == null) {
            return new BillFetchResult.UnknownBiller();
        }
        if (biller.status() == BillerRepository.Biller.Status.DISABLED) {
            return new BillFetchResult.Unavailable("DISABLED");
        }
        BillerAdapter adapter = adapters.get(biller.code());
        if (adapter == null) {
            return new BillFetchResult.Unavailable("NOT_CONNECTED");   // in the registry but not configured
        }
        return executor.fetch(biller.code(), () -> adapter.fetchBill(consumerNumber));
    }

    @Override
    public boolean isAvailable(UUID billerId) {
        return billers.findById(billerId)
                .filter(biller -> biller.status() == BillerRepository.Biller.Status.ACTIVE)
                .filter(biller -> adapters.containsKey(biller.code()))
                .map(biller -> !"OPEN".equals(executor.breakerState(biller.code())))
                .orElse(false);
    }

    @Override
    public String name(UUID billerId) {
        return billers.findById(billerId).map(BillerRepository.Biller::name).orElse("Biller");
    }

    @Override
    public BillerPayResult pay(UUID billerId, String consumerNumber, BigDecimal amount, String reference) {
        BillerRepository.Biller biller = billers.findById(billerId).orElse(null);
        BillerAdapter adapter = biller == null ? null : adapters.get(biller.code());
        if (adapter == null) {
            return new BillerPayResult.NotProcessed("NOT_CONNECTED");
        }
        return executor.call(biller.code(), () -> adapter.pay(consumerNumber, amount, reference),
                DefaultBillerService::payFailure);
    }

    /** The one rule that matters most: only a known "not processed" may be retried; the rest is Unknown. */
    static BillerPayResult payFailure(BillerCallExecutor.Failure failure) {
        return switch (failure) {
            case CIRCUIT_OPEN, BUSY, NOT_PROCESSED -> new BillerPayResult.NotProcessed(failure.name());
            case TIMEOUT, ERROR -> new BillerPayResult.Unknown(failure.name());
        };
    }

    @Override
    public BillerStatusResult status(UUID billerId, String reference) {
        BillerRepository.Biller biller = billers.findById(billerId).orElse(null);
        BillerAdapter adapter = biller == null ? null : adapters.get(biller.code());
        if (adapter == null) {
            return new BillerStatusResult.Pending("NOT_CONNECTED");
        }
        return executor.call(biller.code(), () -> adapter.status(reference), failure -> new BillerStatusResult.Pending(failure.name()));
    }
}
