import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Biller, BillerAccount, listBillerAccounts, listBillers } from 'api-client';
import { forkJoin } from 'rxjs';
import { Banner } from 'ui';
import { FriendlyError, friendlyError } from '../core/problem';

/** /accounts: the customer's linked biller accounts. */
@Component({
  selector: 'app-accounts',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner],
  template: `
    <div class="title-row">
      <h1>My accounts</h1>
      @if (accounts().length > 0) {
        <a class="bp-button primary" routerLink="/accounts/new">Link an account</a>
      }
    </div>

    @if (loading()) {
      <p role="status">Loading your accounts…</p>
    } @else if (error(); as e) {
      <ui-banner kind="error">
        {{ e.message }}
        <button class="bp-button" type="button" (click)="load()">Retry</button>
      </ui-banner>
    } @else if (accounts().length === 0) {
      <div class="bp-card empty">
        <h2>No accounts yet</h2>
        <p>Link your electricity account once, and BillPay fetches your bills for you.</p>
        <a class="bp-button primary" routerLink="/accounts/new">Link your first account</a>
      </div>
    } @else {
      <ul class="list">
        @for (account of accounts(); track account.id) {
          <li class="bp-card account">
            <div>
              <div class="name">{{ account.nickname || billerName(account.biller_id) }}</div>
              <div class="bp-hint">{{ billerName(account.biller_id) }} · Consumer number {{ account.consumer_number_masked }}</div>
            </div>
            <a class="bp-button" [routerLink]="['/accounts', account.id, 'bills']">View bills</a>
          </li>
        }
      </ul>
    }
  `,
  styles: `
    .title-row { display: flex; justify-content: space-between; align-items: center; gap: var(--bp-space-4); margin-bottom: var(--bp-space-4); }
    .title-row h1 { margin: 0; }
    .list { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--bp-space-3); }
    .account { display: flex; justify-content: space-between; align-items: center; gap: var(--bp-space-4); flex-wrap: wrap; }
    .name { font-weight: 700; font-size: var(--bp-size-md); }
    .empty { text-align: center; }
  `,
})
export class Accounts implements OnInit {
  private readonly api = inject(Api);

  protected readonly loading = signal(true);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly accounts = signal<BillerAccount[]>([]);
  private readonly billers = signal<Biller[]>([]);
  private readonly billerNames = computed(() => new Map(this.billers().map((b) => [b.id, b.name])));

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.error.set(null);
    forkJoin({ accounts: this.api.invoke(listBillerAccounts), billers: this.api.invoke(listBillers) }).subscribe({
      next: ({ accounts, billers }) => {
        this.accounts.set(accounts.items);
        this.billers.set(billers.items);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.loading.set(false);
      },
    });
  }

  protected billerName(id: string): string {
    return this.billerNames().get(id) ?? 'Biller';
  }
}
