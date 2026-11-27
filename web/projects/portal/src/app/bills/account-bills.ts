import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Bill, FriendlyError, friendlyError, listBills, refreshBills } from 'api-client';
import { Observable } from 'rxjs';
import { Banner, BillStatusBadge, IndianDatePipe, MoneyPipe } from 'ui';

type BillsResponse = { items: Bill[]; biller_status: 'AVAILABLE' | 'UNAVAILABLE'; from_cache: boolean };

/**
 * /accounts/:id/bills: an account's bills. When the biller is down, the last saved bill is still
 * shown with a calm explanation (FR-BF-3); refreshing asks the biller again right now.
 */
@Component({
  selector: 'app-account-bills',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner, BillStatusBadge, MoneyPipe, IndianDatePipe],
  template: `
    <a routerLink="/accounts">← My accounts</a>
    <div class="title-row">
      <h1>Bills</h1>
      <button class="bp-button" type="button" (click)="refresh()" [disabled]="refreshing() || loading()">
        {{ refreshing() ? 'Checking with your biller…' : 'Refresh from biller' }}
      </button>
    </div>

    @if (billerDown()) {
      <ui-banner kind="warning">
        We couldn't reach your biller just now, so this is your last saved bill.
        Nothing has changed with your account. Try refreshing in a few minutes.
      </ui-banner>
    }
    @if (error(); as e) {
      <ui-banner [kind]="e.code === 'BILLER_UNAVAILABLE' || e.code === 'RATE_LIMITED' ? 'warning' : 'error'">
        {{ e.message }}
        @if (e.traceId) { <details><summary>Details</summary>Reference: {{ e.traceId }}</details> }
      </ui-banner>
    }

    @if (loading()) {
      <p role="status">Fetching your bills…</p>
    } @else if (bills().length === 0) {
      <div class="bp-card">No bills yet for this account.</div>
    } @else {
      <ul class="list" aria-live="polite">
        @for (bill of bills(); track bill.id) {
          <li class="bp-card bill">
            <div class="top">
              <ui-bill-status [status]="bill.status" />
              <span class="bp-hint">Bill {{ bill.bill_ref }}</span>
            </div>
            <div class="amount bp-amount">{{ bill.amount | money }}</div>
            <div class="facts">
              <span>Due {{ bill.due_date | indianDate }}</span>
              @if (bill.bill_date) { <span class="bp-hint">Issued {{ bill.bill_date | indianDate }}</span> }
            </div>
            @if (!bill.payable && bill.status !== 'PAID') {
              <p class="note">Your biller is not accepting online payment for this bill right now. Please contact them.</p>
            } @else if (bill.status !== 'PAID') {
              <a class="bp-button primary pay" [routerLink]="['/pay', bill.id]">Pay {{ bill.amount | money }}</a>
            }
            <p class="bp-hint fetched">Checked with your biller {{ bill.fetched_at | indianDate }}</p>
          </li>
        }
      </ul>
    }
  `,
  styles: `
    .title-row { display: flex; justify-content: space-between; align-items: center; gap: var(--bp-space-4); margin: var(--bp-space-3) 0 var(--bp-space-4); }
    .title-row h1 { margin: 0; }
    .list { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--bp-space-3); }
    .top { display: flex; justify-content: space-between; align-items: center; }
    .amount { font-size: var(--bp-size-2xl); font-weight: 700; margin: var(--bp-space-3) 0 var(--bp-space-1); }
    .facts { display: flex; gap: var(--bp-space-4); flex-wrap: wrap; }
    .note { margin: var(--bp-space-3) 0 0; }
    .pay { margin-top: var(--bp-space-3); }
    .fetched { margin: var(--bp-space-2) 0 0; font-size: var(--bp-size-xs); }
    details { margin-top: var(--bp-space-2); font-size: var(--bp-size-xs); color: var(--bp-text-muted); }
  `,
})
export class AccountBills implements OnInit {
  private readonly api = inject(Api);

  /** The :id from the URL, bound by the router. */
  readonly id = input.required<string>();

  protected readonly loading = signal(true);
  protected readonly refreshing = signal(false);
  protected readonly bills = signal<Bill[]>([]);
  protected readonly billerDown = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  ngOnInit(): void {
    this.fetch(this.api.invoke(listBills, { id: this.id() }), this.loading);
  }

  protected refresh(): void {
    this.fetch(this.api.invoke(refreshBills, { id: this.id() }), this.refreshing);
  }

  private fetch(request: Observable<BillsResponse>, busy: ReturnType<typeof signal<boolean>>): void {
    busy.set(true);
    this.error.set(null);
    request.subscribe({
      next: (response) => {
        this.bills.set(response.items);
        this.billerDown.set(response.biller_status === 'UNAVAILABLE');
        busy.set(false);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        busy.set(false);
      },
    });
  }
}
