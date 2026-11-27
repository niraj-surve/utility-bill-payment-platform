import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, FriendlyError, Payment, Quote, friendlyError, getQuote, startPayment } from 'api-client';
import { Banner, MoneyPipe } from 'ui';
import { CheckoutLauncher } from './checkout';

/**
 * /pay/:billId: confirm the full bill amount, the 1% fee and the total, then open the checkout.
 *
 * Never double-submit (UI/UX Design principle 2): the idempotency key is made once when this
 * screen opens and sent with every attempt, so a double click or a retry after a network error
 * can only ever create one payment; the button is disabled while a request is in flight.
 */
@Component({
  selector: 'app-pay-bill',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner, MoneyPipe],
  template: `
    <div class="narrow">
      <a routerLink="/accounts">← My accounts</a>
      <h1>Pay your bill</h1>

      @if (error(); as e) {
        <ui-banner [kind]="e.code === 'BILLER_UNAVAILABLE' ? 'warning' : 'error'">
          {{ e.message }}
          @if (e.code === 'BILL_ALREADY_PAID') { <a routerLink="/payments">See my payments</a> }
          @if (e.traceId) { <details><summary>Details</summary>Reference: {{ e.traceId }}</details> }
        </ui-banner>
      }

      @if (quote(); as q) {
        <div class="bp-card summary">
          <div class="label">Bill amount</div>
          <div class="amount bp-amount">{{ q.amount | money }}</div>
          <p class="bp-hint">The full bill amount. Partial payments are not possible.</p>
          <dl>
            <div><dt>Convenience fee (1%)</dt><dd class="bp-amount">{{ q.fee | money }}</dd></div>
            <div class="total"><dt>You pay</dt><dd class="bp-amount">{{ q.total | money }}</dd></div>
          </dl>

          @if (payment(); as p) {
            @if (simulated()) {
              <div class="sim" role="group" aria-labelledby="sim-title">
                <h2 id="sim-title">Test checkout</h2>
                <p class="bp-hint">No Razorpay keys are configured, so this simulates the payment window. No money moves.</p>
                <div class="sim-actions">
                  <button class="bp-button primary" type="button" (click)="simulate('success')" [disabled]="busy()">
                    Pay {{ q.total | money }} (test)
                  </button>
                  <button class="bp-button" type="button" (click)="simulate('failure')" [disabled]="busy()">Decline (test)</button>
                </div>
              </div>
            }
          } @else {
            <button class="bp-button primary block pay" type="button" (click)="pay()" [disabled]="busy()">
              {{ busy() ? 'Starting your payment…' : 'Pay ' + (q.total | money) }}
            </button>
          }
          <p class="bp-hint secure">Card, UPI and bank details are entered on Razorpay's secure page; BillPay never sees them.</p>
        </div>
      } @else if (!error()) {
        <p role="status">Preparing your payment…</p>
      }
    </div>
  `,
  styles: `
    .narrow { max-width: 520px; }
    h1 { margin-top: var(--bp-space-3); }
    .label { color: var(--bp-text-muted); }
    .amount { font-size: var(--bp-size-2xl); font-weight: 700; }
    dl { margin: var(--bp-space-4) 0; border-top: 1px solid var(--bp-border); }
    dl div { display: flex; justify-content: space-between; padding: var(--bp-space-2) 0; }
    dt, dd { margin: 0; }
    .total { font-weight: 700; font-size: var(--bp-size-md); border-top: 1px solid var(--bp-border); }
    .pay { margin-top: var(--bp-space-2); }
    .secure { margin: var(--bp-space-3) 0 0; }
    .sim { border: 1px dashed var(--bp-primary); border-radius: var(--bp-radius); padding: var(--bp-space-4); }
    .sim h2 { font-size: var(--bp-size-md); }
    .sim-actions { display: flex; gap: var(--bp-space-3); flex-wrap: wrap; }
    details { margin-top: var(--bp-space-2); font-size: var(--bp-size-xs); color: var(--bp-text-muted); }
  `,
})
export class PayBill implements OnInit {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly checkout = inject(CheckoutLauncher);

  readonly billId = input.required<string>();

  /** Made once per screen, reused on every attempt: the server turns repeats into one payment. */
  private readonly idempotencyKey = crypto.randomUUID();

  protected readonly quote = signal<Quote | null>(null);
  protected readonly payment = signal<Payment | null>(null);
  protected readonly simulated = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  ngOnInit(): void {
    this.api.invoke(getQuote, { id: this.billId() }).subscribe({
      next: (quote) => this.quote.set(quote),
      error: (e: unknown) => this.error.set(friendlyError(e)),
    });
  }

  protected pay(): void {
    const quote = this.quote();
    if (!quote || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.api
      .invoke(startPayment, { 'Idempotency-Key': this.idempotencyKey, body: { bill_id: this.billId(), amount: quote.amount } })
      .subscribe({
        next: async (payment) => {
          if (payment.state !== 'INITIATED' || !payment.checkout) {
            this.router.navigate(['/payments', payment.id]);   // a replay of a payment already under way
            return;
          }
          this.payment.set(payment);
          if (this.checkout.isSimulated(payment.checkout)) {
            this.simulated.set(true);
            this.busy.set(false);
            return;
          }
          await this.checkout.openRazorpay(payment.id, payment.checkout, {}).catch(() => 'dismissed');
          this.router.navigate(['/payments', payment.id]);
        },
        error: (e: unknown) => {
          this.error.set(friendlyError(e));
          this.busy.set(false);
        },
      });
  }

  protected simulate(outcome: 'success' | 'failure'): void {
    const payment = this.payment();
    if (!payment?.checkout) {
      return;
    }
    this.busy.set(true);
    this.checkout.simulate(payment.id, payment.checkout, outcome).subscribe({
      next: () => this.router.navigate(['/payments', payment.id]),
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.busy.set(false);
      },
    });
  }
}
