import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, OpsPaymentRow, PaymentState, opsSearchPayments } from 'api-client';
import { IndianDatePipe, MoneyPipe } from 'ui';

const STATES: PaymentState[] = ['INITIATED', 'GATEWAY_PAID', 'BILLER_CONFIRMED', 'COMPLETED', 'BILLER_UNKNOWN', 'FAILED',
  'REFUND_PENDING', 'REFUNDED', 'MANUAL_REVIEW'];

/** /payments: find a payment by customer, state, date or amount (UI/UX Design: Payment search). */
@Component({
  selector: 'app-payment-search',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, IndianDatePipe, MoneyPipe],
  template: `
    <h1>Payments</h1>
    <form class="c-toolbar" [formGroup]="form" (ngSubmit)="search()">
      <div class="bp-field"><label for="email">Customer email</label><input id="email" formControlName="user_email" /></div>
      <div class="bp-field"><label for="state">State</label>
        <select id="state" formControlName="state"><option value="">Any</option>
          @for (s of states; track s) { <option [value]="s">{{ s }}</option> }
        </select></div>
      <div class="bp-field"><label for="from">From</label><input id="from" type="date" formControlName="from" /></div>
      <div class="bp-field"><label for="to">To</label><input id="to" type="date" formControlName="to" /></div>
      <div class="bp-field"><label for="min">Min ₹</label><input id="min" formControlName="amount_min" inputmode="decimal" /></div>
      <div class="bp-field"><label for="max">Max ₹</label><input id="max" formControlName="amount_max" inputmode="decimal" /></div>
      <button class="bp-button primary" type="submit">Search</button>
    </form>
    <table class="c-table">
      <caption class="visually-hidden">Payments</caption>
      <thead><tr><th scope="col">Started</th><th scope="col">State</th><th scope="col">Customer</th><th scope="col">Biller</th><th scope="col" class="num">Total</th></tr></thead>
      <tbody>
        @for (p of rows(); track p.id) {
          <tr>
            <td><a [routerLink]="['/payments', p.id]">{{ p.created_at | indianDate }}</a></td>
            <td><span class="c-state">{{ p.state }}</span></td>
            <td>{{ p.user_email }}</td>
            <td>{{ p.biller_name }}</td>
            <td class="num">{{ p.total | money }}</td>
          </tr>
        } @empty { <tr><td colspan="5" class="c-muted">No payments match.</td></tr> }
      </tbody>
    </table>
  `,
})
export class PaymentSearch implements OnInit {
  private readonly api = inject(Api);
  readonly state = input<string>();
  protected readonly states = STATES;
  protected readonly rows = signal<OpsPaymentRow[]>([]);
  protected readonly form = inject(NonNullableFormBuilder).group({
    user_email: '', state: '', from: '', to: '', amount_min: '', amount_max: '',
  });

  ngOnInit(): void {
    if (this.state()) {
      this.form.controls.state.setValue(this.state()!);
    }
    this.search();
  }

  protected search(): void {
    const v = this.form.getRawValue();
    const params = Object.fromEntries(Object.entries(v).filter(([, value]) => value !== '')) as Parameters<typeof opsSearchPayments>[2];
    this.api.invoke(opsSearchPayments, { ...params, limit: 100 }).subscribe((page) => this.rows.set(page.items));
  }
}
