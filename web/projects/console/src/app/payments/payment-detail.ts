import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  Api, FriendlyError, OpsPaymentDetail, Session, friendlyError, opsPaymentDetail, opsRecheckPayment, opsRequestRefund,
  opsResolvePayment,
} from 'api-client';
import { Banner, IndianDatePipe, MoneyPipe } from 'ui';

/**
 * /payments/:id: four panels for the four questions an operator asks (UI/UX Design: back-office
 * payment detail): what happened, what Razorpay said, where the money is, and refunds. Actions
 * appear only where the state allows them; the API enforces the same rules.
 */
@Component({
  selector: 'app-payment-detail',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, FormsModule, Banner, IndianDatePipe, MoneyPipe],
  template: `
    <a routerLink="/payments">← Payments</a>
    @if (d(); as d) {
      <h1>Payment <span class="c-state">{{ d.payment.state }}</span></h1>
      <p class="c-muted">{{ d.payment.id }} · {{ d.payment.user_email }} · {{ d.payment.biller_name }} ·
        bill {{ d.payment.amount | money }} + fee {{ d.payment.fee | money }} = <strong>{{ d.payment.total | money }}</strong></p>

      @if (message(); as m) { <ui-banner kind="success">{{ m }}</ui-banner> }
      @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }

      <div class="c-actions">
        @if (d.payment.state === 'BILLER_UNKNOWN' || d.payment.state === 'GATEWAY_PAID') {
          <button class="bp-button" type="button" (click)="recheck()" [disabled]="busy()">Ask the biller now</button>
        }
        @if (d.payment.state === 'GATEWAY_PAID' && !d.refund) {
          <input [(ngModel)]="refundReason" placeholder="Refund reason" aria-label="Refund reason" />
          <button class="bp-button" type="button" (click)="refund()" [disabled]="busy() || !refundReason">Refund</button>
        }
        @if (d.payment.state === 'MANUAL_REVIEW' && isSupervisor()) {
          <input [(ngModel)]="note" placeholder="Resolution note (required)" aria-label="Resolution note" />
          <button class="bp-button" type="button" (click)="resolve('COMPLETE')" [disabled]="busy() || !note">Biller holds it: complete</button>
          <button class="bp-button" type="button" (click)="resolve('REFUND')" [disabled]="busy() || !note">Refund the customer</button>
        }
      </div>

      <div class="c-grid">
        <section>
          <h2>Timeline</h2>
          <table class="c-table"><tbody>
            @for (t of d.timeline; track $index) {
              <tr><td><span class="c-state">{{ t.to_state }}</span><div class="c-muted">{{ t.reason }}</div></td>
                  <td>{{ t.actor }}</td><td>{{ t.at | indianDate }}</td></tr>
            }
          </tbody></table>
        </section>
        <section>
          <h2>Gateway (Razorpay)</h2>
          <p class="c-muted">Order {{ d.razorpay_order_id ?? '—' }} · payment {{ d.razorpay_payment_id ?? '—' }}</p>
          <table class="c-table"><tbody>
            @for (e of d.gateway_events; track e.event_id) {
              <tr><td>{{ e.type }}</td><td>{{ e.outcome }}</td><td>{{ e.received_at | indianDate }}</td></tr>
            } @empty { <tr><td class="c-muted">No webhooks yet.</td></tr> }
          </tbody></table>
        </section>
        <section>
          <h2>Ledger</h2>
          <table class="c-table">
            <thead><tr><th scope="col">Kind</th><th scope="col">Account</th><th scope="col" class="num">Debit</th><th scope="col" class="num">Credit</th></tr></thead>
            <tbody>
              @for (l of d.ledger; track l.entry_no) {
                <tr><td>{{ l.kind }}</td><td>{{ l.account }}</td>
                    <td class="num">{{ l.side === 'DEBIT' ? (l.amount | money) : '' }}</td>
                    <td class="num">{{ l.side === 'CREDIT' ? (l.amount | money) : '' }}</td></tr>
              } @empty { <tr><td colspan="4" class="c-muted">No money moved yet.</td></tr> }
            </tbody>
          </table>
        </section>
        <section>
          <h2>Refund and receipt</h2>
          @if (d.refund; as r) {
            <p><span class="c-state">{{ r['status'] }}</span> requested by {{ r['requested_by'] }}: {{ r['reason'] }}</p>
          } @else { <p class="c-muted">No refund.</p> }
          <p>Receipt: {{ d.receipt_number ?? '—' }}</p>
        </section>
      </div>
    } @else if (error(); as e) {
      <ui-banner kind="error">{{ e.message }}</ui-banner>
    } @else { <p role="status">Loading…</p> }
  `,
})
export class PaymentDetail implements OnInit {
  private readonly api = inject(Api);
  private readonly session = inject(Session);

  readonly id = input.required<string>();

  protected readonly d = signal<OpsPaymentDetail | null>(null);
  protected readonly busy = signal(false);
  protected readonly message = signal<string | null>(null);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly isSupervisor = computed(() => this.session.user()?.role === 'SUPERVISOR');
  protected refundReason = '';
  protected note = '';

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsPaymentDetail, { id: this.id() }).subscribe({
      next: (d) => this.d.set(d),
      error: (e: unknown) => this.error.set(friendlyError(e)),
    });
  }

  protected recheck(): void {
    this.act(this.api.invoke(opsRecheckPayment, { id: this.id() }), 'Asked the biller; the result appears in the timeline shortly.');
  }

  protected refund(): void {
    this.act(this.api.invoke(opsRequestRefund, { id: this.id(), 'Idempotency-Key': crypto.randomUUID(), body: { reason: this.refundReason } }),
      'Refund requested. Above ₹5,000 it waits for a second operator.');
  }

  protected resolve(outcome: 'COMPLETE' | 'REFUND'): void {
    this.act(this.api.invoke(opsResolvePayment, { id: this.id(), body: { outcome, note: this.note } }),
      outcome === 'COMPLETE' ? 'Payment completed.' : 'Refund requested.');
  }

  private act(request: import('rxjs').Observable<unknown>, done: string): void {
    this.busy.set(true);
    this.error.set(null);
    this.message.set(null);
    request.subscribe({
      next: () => {
        this.message.set(done);
        this.busy.set(false);
        setTimeout(() => this.load(), 1500);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.busy.set(false);
      },
    });
  }
}
