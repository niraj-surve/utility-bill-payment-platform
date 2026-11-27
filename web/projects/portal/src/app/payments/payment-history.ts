import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, FriendlyError, Payment, friendlyError, listPayments } from 'api-client';
import { Banner, IndianDatePipe, MoneyPipe } from 'ui';

/** /payments: past payments, newest first, loaded a page at a time. */
@Component({
  selector: 'app-payment-history',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner, MoneyPipe, IndianDatePipe],
  template: `
    <h1>My payments</h1>
    @if (error(); as e) {
      <ui-banner kind="error">{{ e.message }} <button class="bp-button" type="button" (click)="load()">Retry</button></ui-banner>
    }
    @if (payments().length === 0 && !loading()) {
      <div class="bp-card">No payments yet. Pay a bill from <a routerLink="/accounts">My accounts</a>.</div>
    } @else {
      <table class="bp-card">
        <caption class="visually-hidden">Your payments</caption>
        <thead><tr><th scope="col">Date</th><th scope="col">Status</th><th scope="col" class="num">Total</th><th scope="col"><span class="visually-hidden">Open</span></th></tr></thead>
        <tbody>
          @for (p of payments(); track p.id) {
            <tr>
              <td>{{ p.created_at | indianDate }}</td>
              <td>{{ p.display_status }}</td>
              <td class="num bp-amount">{{ p.total | money }}</td>
              <td><a [routerLink]="['/payments', p.id]">Open</a></td>
            </tr>
          }
        </tbody>
      </table>
    }
    @if (nextCursor()) {
      <button class="bp-button" type="button" (click)="load()" [disabled]="loading()">{{ loading() ? 'Loading…' : 'Load more' }}</button>
    }
  `,
  styles: `
    table { width: 100%; border-collapse: collapse; padding: 0; margin-bottom: var(--bp-space-4); }
    th, td { text-align: left; padding: var(--bp-space-3) var(--bp-space-4); border-bottom: 1px solid var(--bp-border); }
    .num { text-align: right; }
  `,
})
export class PaymentHistory implements OnInit {
  private readonly api = inject(Api);

  protected readonly payments = signal<Payment[]>([]);
  protected readonly nextCursor = signal<string | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.invoke(listPayments, { limit: 20, cursor: this.nextCursor() ?? undefined }).subscribe({
      next: (page) => {
        this.payments.update((existing) => [...existing, ...page.items]);
        this.nextCursor.set(page.next_cursor ?? null);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.loading.set(false);
      },
    });
  }
}
