import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, opsQueue } from 'api-client';
import { IndianDatePipe, MoneyPipe } from 'ui';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Row = Record<string, any>;

/** /queue: everything that needs a person (UI/UX Design: Work queue). */
@Component({
  selector: 'app-queue',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, IndianDatePipe, MoneyPipe],
  template: `
    <h1>Work queue</h1>
    <div class="c-grid">
      <section>
        <h2>Payments needing attention ({{ payments().length }})</h2>
        <table class="c-table">
          <thead><tr><th scope="col">State</th><th scope="col">Since</th><th scope="col" class="num">Amount</th></tr></thead>
          <tbody>
            @for (p of payments(); track p['id']) {
              <tr>
                <td><a [routerLink]="['/payments', p['id']]"><span class="c-state">{{ p['state'] }}</span></a></td>
                <td>{{ p['state_entered_at'] | indianDate }}</td>
                <td class="num">{{ money(p['amount']) | money }}</td>
              </tr>
            } @empty { <tr><td colspan="3" class="c-muted">Nothing waiting.</td></tr> }
          </tbody>
        </table>
      </section>
      <section>
        <h2>Refunds awaiting approval ({{ refunds().length }})</h2>
        <p><a routerLink="/refunds">Open refund approvals</a></p>
        <h2>Open disputes ({{ disputes().length }})</h2>
        <table class="c-table">
          <tbody>
            @for (d of disputes(); track d['dispute_id']) {
              <tr><td><a [routerLink]="['/disputes', d['dispute_id']]">{{ d['reason'] }}</a></td><td>{{ d['status'] }}</td></tr>
            } @empty { <tr><td class="c-muted">No open disputes.</td></tr> }
          </tbody>
        </table>
        <h2>Reconciliation exceptions ({{ recon().length }})</h2>
        <table class="c-table">
          <tbody>
            @for (r of recon(); track r['item_id']) {
              <tr><td><a [routerLink]="['/reconciliation', r['run_id']]"><span class="c-state">{{ r['result'] }}</span></a></td><td class="c-muted">{{ r['detail'] }}</td></tr>
            } @empty { <tr><td class="c-muted">No mismatches.</td></tr> }
          </tbody>
        </table>
      </section>
    </div>
  `,
})
export class Queue implements OnInit {
  private readonly api = inject(Api);
  protected readonly payments = signal<Row[]>([]);
  protected readonly refunds = signal<Row[]>([]);
  protected readonly disputes = signal<Row[]>([]);
  protected readonly recon = signal<Row[]>([]);

  ngOnInit(): void {
    this.api.invoke(opsQueue).subscribe((q) => {
      this.payments.set((q.payments ?? []) as Row[]);
      this.refunds.set((q.refunds_awaiting_approval ?? []) as Row[]);
      this.disputes.set((q.open_disputes ?? []) as Row[]);
      this.recon.set((q.reconciliation_exceptions ?? []) as Row[]);
    });
  }

  /** The queue's raw numbers come as JSON numbers; the money pipe wants two-decimal strings. */
  protected money(value: number | string): string {
    return typeof value === 'number' ? value.toFixed(2) : value;
  }
}
