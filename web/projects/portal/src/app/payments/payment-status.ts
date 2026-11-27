import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, FriendlyError, Payment, friendlyError, getPayment, getReceipt$Pdf } from 'api-client';
import { Banner, IndianDatePipe, MoneyPipe } from 'ui';
import { STATUS_COPY } from './status-copy';

/**
 * /payments/:id: live status until a final state (UI/UX Design: Payment polling). Polls every 2 s,
 * slowing to 15 s, stops on COMPLETED, REFUNDED or FAILED, and keeps going through BILLER_UNKNOWN
 * with the reassurance text. The status is announced to screen readers when it changes.
 */
@Component({
  selector: 'app-payment-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner, MoneyPipe, IndianDatePipe],
  template: `
    <div class="narrow">
      <a routerLink="/payments">← My payments</a>
      @if (payment(); as p) {
        <h1 aria-live="polite">{{ p.display_status }}</h1>
        <ui-banner [kind]="copy()!.kind">{{ copy()!.text }}</ui-banner>

        <div class="bp-card">
          <div class="amount bp-amount">{{ p.total | money }}</div>
          <p class="bp-hint">Bill {{ p.amount | money }} + fee {{ p.fee | money }} · started {{ p.created_at | indianDate }}</p>

          @if (p.state === 'COMPLETED') {
            <p>Receipt <strong>{{ p.receipt_number }}</strong></p>
            <button class="bp-button primary" type="button" (click)="downloadReceipt()" [disabled]="downloading()">
              {{ downloading() ? 'Preparing…' : 'Download receipt (PDF)' }}
            </button>
          }
          @if (p.state === 'FAILED') {
            <a class="bp-button primary" [routerLink]="['/pay', p.bill_id]">Pay again</a>
          }
          @if (p.state !== 'INITIATED') {
            <p><a [routerLink]="['/disputes/new']" [queryParams]="{ payment: p.id }">Report a problem with this payment</a></p>
          }

          <h2>Timeline</h2>
          <ol class="timeline">
            @for (step of p.timeline ?? []; track $index) {
              <li><span>{{ step.display_status }}</span> <span class="bp-hint">{{ step.at | indianDate }}</span></li>
            }
          </ol>
          @if (!copy()!.final) {
            <p class="bp-hint" role="status">Checking for updates…</p>
          }
        </div>
      } @else if (error(); as e) {
        <ui-banner kind="error">{{ e.message }}</ui-banner>
      } @else {
        <p role="status">Loading your payment…</p>
      }
    </div>
  `,
  styles: `
    .narrow { max-width: 560px; }
    h1 { margin-top: var(--bp-space-3); }
    .amount { font-size: var(--bp-size-2xl); font-weight: 700; }
    .timeline { padding-left: var(--bp-space-5); }
    .timeline li { margin-bottom: var(--bp-space-2); }
    .timeline li span:first-child { font-weight: 600; margin-right: var(--bp-space-2); }
  `,
})
export class PaymentStatus implements OnInit {
  private readonly api = inject(Api);

  readonly id = input.required<string>();

  protected readonly payment = signal<Payment | null>(null);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly downloading = signal(false);
  protected readonly copy = computed(() => {
    const p = this.payment();
    return p ? STATUS_COPY[p.state] : null;
  });

  private timer: ReturnType<typeof setTimeout> | undefined;
  private delayMs = 2000;

  constructor() {
    inject(DestroyRef).onDestroy(() => clearTimeout(this.timer));
  }

  ngOnInit(): void {
    this.poll();
  }

  private poll(): void {
    this.api.invoke(getPayment, { id: this.id() }).subscribe({
      next: (payment) => {
        this.payment.set(payment);
        if (!STATUS_COPY[payment.state].final) {
          this.schedule();
        }
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.schedule();   // a network blip should not stop the status updates
      },
    });
  }

  /** 2 s, then 1.5x longer each time, at most 15 s. */
  private schedule(): void {
    this.timer = setTimeout(() => this.poll(), this.delayMs);
    this.delayMs = Math.min(Math.round(this.delayMs * 1.5), 15000);
  }

  protected downloadReceipt(): void {
    const p = this.payment();
    if (!p) {
      return;
    }
    this.downloading.set(true);
    this.api.invoke(getReceipt$Pdf, { id: p.id }).subscribe({
      next: (pdf) => {
        const url = URL.createObjectURL(pdf);
        const link = document.createElement('a');
        link.href = url;
        link.download = `receipt-${p.receipt_number}.pdf`;
        link.click();
        URL.revokeObjectURL(url);
        this.downloading.set(false);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.downloading.set(false);
      },
    });
  }
}
