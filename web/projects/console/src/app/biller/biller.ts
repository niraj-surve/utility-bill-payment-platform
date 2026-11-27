import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Api, billerPayments, billerSettlements$Json } from 'api-client';
import { IndianDatePipe, MoneyPipe } from 'ui';

/** /biller: payments received and settlements owed, for the biller user's own biller only. */
@Component({
  selector: 'app-biller-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IndianDatePipe, MoneyPipe],
  template: `
    <h1>Payments received</h1>
    <table class="c-table">
      <thead><tr><th scope="col">Date</th><th scope="col">Payment</th><th scope="col">State</th><th scope="col" class="num">Amount</th></tr></thead>
      <tbody>
        @for (p of payments(); track p.id) {
          <tr><td>{{ p.created_at | indianDate }}</td><td class="c-muted">{{ p.id }}</td><td><span class="c-state">{{ p.state }}</span></td>
            <td class="num">{{ p.amount | money }}</td></tr>
        } @empty { <tr><td colspan="4" class="c-muted">No payments yet.</td></tr> }
      </tbody>
    </table>

    <h2>Settlements (last 30 days)</h2>
    <p><button class="bp-button" type="button" (click)="downloadCsv()">Download settlement report (CSV)</button></p>
    <table class="c-table">
      <thead><tr><th scope="col">Day</th><th scope="col" class="num">Payments</th><th scope="col" class="num">Owed to you</th></tr></thead>
      <tbody>
        @for (d of days(); track d.date) {
          <tr><td>{{ d.date | indianDate }}</td><td class="num">{{ d.payments }}</td><td class="num">{{ d.amount | money }}</td></tr>
        } @empty { <tr><td colspan="3" class="c-muted">Nothing settled yet.</td></tr> }
        <tr><th scope="row" colspan="2">Total</th><td class="num"><strong>{{ total() | money }}</strong></td></tr>
      </tbody>
    </table>
  `,
})
export class BillerHome implements OnInit {
  private readonly api = inject(Api);
  private readonly http = inject(HttpClient);
  protected readonly payments = signal<{ id: string; state: string; amount: string; created_at: string }[]>([]);
  protected readonly days = signal<{ date: string; payments: number; amount: string }[]>([]);
  protected readonly total = signal('0.00');

  ngOnInit(): void {
    this.api.invoke(billerPayments, {}).subscribe((p) => this.payments.set(p.items));
    this.api.invoke(billerSettlements$Json, {}).subscribe((s) => {
      this.days.set(s.days);
      this.total.set(s.total);
    });
  }

  /** The same endpoint with Accept: text/csv; the interceptor adds the token. */
  protected downloadCsv(): void {
    this.http.get('/api/v1/biller/settlements', { headers: { Accept: 'text/csv' }, responseType: 'blob' }).subscribe((csv) => {
      const url = URL.createObjectURL(csv);
      const link = document.createElement('a');
      link.href = url;
      link.download = 'settlements.csv';
      link.click();
      URL.revokeObjectURL(url);
    });
  }
}
