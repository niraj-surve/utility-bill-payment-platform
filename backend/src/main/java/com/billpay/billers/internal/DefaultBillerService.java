package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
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
}
