package com.billpay.billers.internal;

import com.billpay.audit.Audit;
import com.billpay.billers.BillerAdmin;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultBillerAdmin implements BillerAdmin {

    private final BillerRepository billers;
    private final BillerCallExecutor executor;
    private final JdbcClient jdbc;
    private final Audit audit;

    DefaultBillerAdmin(BillerRepository billers, BillerCallExecutor executor, JdbcClient jdbc, Audit audit) {
        this.billers = billers;
        this.executor = executor;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Override
    public List<BillerView> all() {
        return billers.findAll(null).stream().map(this::view).toList();
    }

    @Override
    @Transactional
    public BillerView setStatus(UUID billerId, String status, String actorId, String actorRole, String ip) {
        if (!status.equals("ACTIVE") && !status.equals("DISABLED")) {
            throw ApiException.invalidField("status", "Use ACTIVE or DISABLED.");
        }
        BillerRepository.Biller before = billers.findById(billerId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such biller."));
        jdbc.sql("UPDATE billers.biller SET status = :s, updated_at = now(), version = version + 1 WHERE id = :id")
                .param("s", status).param("id", billerId).update();
        audit.record(new Audit.Actor(actorId, actorRole, ip), "BILLER_STATUS_CHANGED", "BILLER", billerId.toString(),
                Map.of("before", before.status().name(), "after", status));
        return view(billers.findById(billerId).orElseThrow());
    }

    private BillerView view(BillerRepository.Biller b) {
        return new BillerView(b.id(), b.code(), b.name(), b.category(), b.status().name(), executor.breakerState(b.code()));
    }
}
