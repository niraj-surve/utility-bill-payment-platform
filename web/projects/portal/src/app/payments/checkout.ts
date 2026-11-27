import { Injectable, inject } from '@angular/core';
import { Api, Checkout, CheckoutResult, reportCheckoutResult, simulateCheckout } from 'api-client';
import { Observable, firstValueFrom } from 'rxjs';

/** Razorpay's checkout script adds this global. */
declare global {
  interface Window {
    Razorpay?: new (options: Record<string, unknown>) => { open(): void; on(event: string, handler: (e: unknown) => void): void };
  }
}

/** How the checkout ended, as far as the browser knows. The webhook decides the real outcome. */
export type CheckoutOutcome = 'submitted' | 'dismissed';

/**
 * Opens the payment window. Real Razorpay (test mode) loads its checkout script only on the pay
 * screen; with the local simulator (key id "sim_...") the pay screen shows its own test panel and
 * calls {@link simulate}. Either way the screen then polls the payment: the browser's result is
 * never trusted to mark anything paid (UI/UX Design: Razorpay checkout).
 */
@Injectable({ providedIn: 'root' })
export class CheckoutLauncher {
  private readonly api = inject(Api);

  isSimulated(checkout: Checkout): boolean {
    return checkout.key_id.startsWith('sim_');
  }

  simulate(paymentId: string, checkout: Checkout, outcome: 'success' | 'failure'): Observable<CheckoutResult> {
    return this.api.invoke(simulateCheckout, { orderId: checkout.order_id, outcome }).pipe();
  }

  async openRazorpay(paymentId: string, checkout: Checkout, prefill: { email?: string }): Promise<CheckoutOutcome> {
    await loadScript('https://checkout.razorpay.com/v1/checkout.js');
    return new Promise<CheckoutOutcome>((resolve) => {
      const razorpay = new window.Razorpay!({
        key: checkout.key_id,
        order_id: checkout.order_id,
        amount: checkout.amount_paise,
        currency: 'INR',
        name: 'BillPay',
        description: 'Bill payment',
        prefill,
        handler: async (result: { razorpay_payment_id: string; razorpay_order_id: string; razorpay_signature: string }) => {
          // Only speeds up the screen; the signed webhook is what marks the payment paid.
          await firstValueFrom(this.api.invoke(reportCheckoutResult, { id: paymentId, body: result })).catch(() => undefined);
          resolve('submitted');
        },
        modal: { ondismiss: () => resolve('dismissed') },
      });
      razorpay.open();
    });
  }
}

function loadScript(src: string): Promise<void> {
  if (document.querySelector(`script[src="${src}"]`)) {
    return Promise.resolve();
  }
  return new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = src;
    script.onload = () => resolve();
    script.onerror = () => reject(new Error('Could not load the payment window'));
    document.head.appendChild(script);
  });
}
