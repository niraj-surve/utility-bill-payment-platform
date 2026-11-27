import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, Dispute, FriendlyError, commentMyDispute, friendlyError, getMyDispute, listMyDisputes, raiseDispute } from 'api-client';
import { Banner, IndianDatePipe } from 'ui';

const STATUS_WORDS: Record<string, string> = {
  OPEN: 'Received', INVESTIGATING: 'We are looking into it', RESOLVED: 'Resolved', REJECTED: 'Closed',
};

/** /disputes: the customer's disputes. */
@Component({
  selector: 'app-dispute-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, IndianDatePipe],
  template: `
    <h1>My disputes</h1>
    <ul class="list">
      @for (d of disputes(); track d.id) {
        <li class="bp-card"><a [routerLink]="['/disputes', d.id]"><strong>{{ d.reason }}</strong></a>
          <div class="bp-hint">{{ words[d.status] }} · {{ d.created_at | indianDate }}</div></li>
      } @empty { <li class="bp-card">No disputes. If something is wrong with a payment, open it from My payments.</li> }
    </ul>
  `,
  styles: `.list { list-style: none; padding: 0; display: grid; gap: var(--bp-space-3); }`,
})
export class DisputeList implements OnInit {
  private readonly api = inject(Api);
  protected readonly disputes = signal<Dispute[]>([]);
  protected readonly words = STATUS_WORDS;

  ngOnInit(): void {
    this.api.invoke(listMyDisputes).subscribe((p) => this.disputes.set(p.items));
  }
}

/** /disputes/new?payment=...: describe the problem. One open dispute per payment. */
@Component({
  selector: 'app-raise-dispute',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Banner],
  template: `
    <div class="narrow">
      <a [routerLink]="['/payments', payment()]">← Payment</a>
      <h1>Report a problem with this payment</h1>
      @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
      <form class="bp-card" (ngSubmit)="submit()">
        <div class="bp-field"><label for="reason">What went wrong?</label>
          <select id="reason" name="reason" [(ngModel)]="reason" required>
            <option value="Bill still shows unpaid">My bill still shows as unpaid</option>
            <option value="Charged twice">I was charged twice</option>
            <option value="Wrong amount">The amount was wrong</option>
            <option value="Refund not received">I have not received my refund</option>
            <option value="Other">Something else</option>
          </select></div>
        <div class="bp-field"><label for="description">Tell us more</label>
          <textarea id="description" name="description" rows="5" maxlength="4000" [(ngModel)]="description" required></textarea></div>
        <button class="bp-button primary" type="submit" [disabled]="busy() || !description">Send</button>
      </form>
    </div>
  `,
  styles: `.narrow { max-width: 560px; } textarea { font: inherit; padding: var(--bp-space-2); border: 1px solid var(--bp-border); border-radius: var(--bp-radius); }`,
})
export class RaiseDispute {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  readonly payment = input.required<string>();
  /** Made once per screen, so a double submit opens one dispute. */
  private readonly key = crypto.randomUUID();
  protected readonly busy = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);
  protected reason = 'Bill still shows unpaid';
  protected description = '';

  protected submit(): void {
    this.busy.set(true);
    this.api.invoke(raiseDispute, { 'Idempotency-Key': this.key, body: { payment_id: this.payment(), reason: this.reason, description: this.description } })
      .subscribe({
        next: (d) => this.router.navigate(['/disputes', d.id]),
        error: (e: unknown) => { this.error.set(friendlyError(e)); this.busy.set(false); },
      });
  }
}

/** /disputes/:id: the shared thread; the customer can reply until it is closed. */
@Component({
  selector: 'app-dispute-thread',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Banner, IndianDatePipe],
  template: `
    <div class="narrow">
      <a routerLink="/disputes">← My disputes</a>
      @if (d(); as d) {
        <h1>{{ d.reason }}</h1>
        <ui-banner [kind]="d.status === 'RESOLVED' ? 'success' : 'info'">{{ words[d.status] }}@if (d.resolution) {: {{ d.resolution }}}</ui-banner>
        <ol class="thread">
          <li class="bp-card"><strong>You</strong> <span class="bp-hint">{{ d.created_at | indianDate }}</span><p>{{ d.description }}</p></li>
          @for (c of d.comments; track c.id) {
            <li class="bp-card"><strong>{{ c.author_role === 'CUSTOMER' ? 'You' : c.author_role === 'BILLER_USER' ? 'Your biller' : 'BillPay support' }}</strong>
              <span class="bp-hint">{{ c.created_at | indianDate }}</span><p>{{ c.body }}</p></li>
          }
        </ol>
        @if (d.status !== 'RESOLVED' && d.status !== 'REJECTED') {
          <div class="bp-field"><label for="reply">Reply</label><textarea id="reply" rows="3" [(ngModel)]="reply"></textarea></div>
          <button class="bp-button primary" type="button" (click)="send()" [disabled]="!reply">Send</button>
        }
      } @else if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    </div>
  `,
  styles: `.narrow { max-width: 640px; } .thread { list-style: none; padding: 0; display: grid; gap: var(--bp-space-3); }
    .thread p { margin: var(--bp-space-2) 0 0; } textarea { font: inherit; padding: var(--bp-space-2); border: 1px solid var(--bp-border); border-radius: var(--bp-radius); }`,
})
export class DisputeThread implements OnInit {
  private readonly api = inject(Api);
  readonly id = input.required<string>();
  protected readonly d = signal<Dispute | null>(null);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly words = STATUS_WORDS;
  protected reply = '';

  ngOnInit(): void {
    this.api.invoke(getMyDispute, { id: this.id() }).subscribe({ next: (d) => this.d.set(d), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }

  protected send(): void {
    this.api.invoke(commentMyDispute, { id: this.id(), body: { body: this.reply } })
      .subscribe({ next: (d) => { this.d.set(d); this.reply = ''; }, error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}
