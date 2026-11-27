import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { Api, FriendlyError, friendlyError, opsDecideRefund, opsQueue } from 'api-client';
import { Banner, IndianDatePipe } from 'ui';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Refund = Record<string, any>;

/** /refunds: refunds above ₹5,000 waiting for a second, different operator (four-eyes). */
@Component({
  selector: 'app-refund-approvals',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Banner, IndianDatePipe],
  template: `
    <h1>Refund approvals</h1>
    <p class="c-muted">You cannot approve a refund you requested yourself.</p>
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    <table class="c-table">
      <thead><tr><th scope="col">Requested</th><th scope="col">By</th><th scope="col">Reason</th><th scope="col" class="num">Amount</th><th scope="col">Decision</th></tr></thead>
      <tbody>
        @for (r of refunds(); track r['id']) {
          <tr>
            <td>{{ r['created_at'] | indianDate }}</td><td>{{ r['requested_by'] }}</td><td>{{ r['reason'] }}</td>
            <td class="num">₹{{ r['amount'] }}</td>
            <td><button class="bp-button" type="button" (click)="decide(r['id'], 'APPROVED')">Approve</button>
                <button class="bp-button" type="button" (click)="decide(r['id'], 'REJECTED')">Reject</button></td>
          </tr>
        } @empty { <tr><td colspan="5" class="c-muted">Nothing waiting for approval.</td></tr> }
      </tbody>
    </table>
  `,
})
export class RefundApprovals implements OnInit {
  private readonly api = inject(Api);
  protected readonly refunds = signal<Refund[]>([]);
  protected readonly error = signal<FriendlyError | null>(null);

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsQueue).subscribe((q) => this.refunds.set((q.refunds_awaiting_approval ?? []) as Refund[]));
  }

  protected decide(id: string, decision: 'APPROVED' | 'REJECTED'): void {
    this.error.set(null);
    this.api.invoke(opsDecideRefund, { id, body: { decision, note: decision === 'APPROVED' ? 'Approved in console' : 'Rejected in console' } })
      .subscribe({ next: () => this.load(), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}
