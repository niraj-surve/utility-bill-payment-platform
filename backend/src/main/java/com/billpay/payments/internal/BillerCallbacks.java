package com.billpay.payments.internal;

import com.billpay.billers.BillerCallbackReceived;
import com.billpay.scheduler.Jobs;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** A biller says the result is ready: run the waiting status check now instead of at its next slot. */
@Component
class BillerCallbacks {

    private final Jobs jobs;

    BillerCallbacks(Jobs jobs) {
        this.jobs = jobs;
    }

    @EventListener
    public void on(BillerCallbackReceived callback) {
        jobs.runNow("biller-status:" + callback.reference());
    }
}
