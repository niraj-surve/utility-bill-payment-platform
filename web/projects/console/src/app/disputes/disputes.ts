import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  Api, Dispute, FriendlyError, Session, billerCommentDispute, billerDispute, billerDisputes, friendlyError, opsCommentDispute,
  opsDispute, opsDisputes, opsResolveDispute,
} from 'api-client';
import { Observable } from 'rxjs';
import { Banner, IndianDatePipe } from 'ui';

/** /disputes: staff see the queue; biller users see disputes on their own biller's payments. */
@Component({
  selector: 'app-dispute-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, IndianDatePipe],
  template: `
    <h1>Disputes</h1>
    <table class="c-table">
      <thead><tr><th scope="col">Opened</th><th scope="col">Reason</th><th scope="col">Raised by</th><th scope="col">Status</th></tr></thead>
      <tbody>
        @for (d of disputes(); track d.id) {
          <tr><td><a [routerLink]="[base(), d.id]">{{ d.created_at | indianDate }}</a></td><td>{{ d.reason }}</td>
              <td>{{ d.raised_by_role }}</td><td><span class="c-state">{{ d.status }}</span></td></tr>
        } @empty { <tr><td colspan="4" class="c-muted">No disputes.</td></tr> }
      </tbody>
    </table>
  `,
})
export class DisputeList implements OnInit {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  protected readonly disputes = signal<Dispute[]>([]);
  protected readonly base = computed(() => (this.session.user()?.role === 'BILLER_USER' ? '/biller/disputes' : '/disputes'));

  ngOnInit(): void {
    const request: Observable<{ items: Dispute[] }> = this.session.user()?.role === 'BILLER_USER'
      ? this.api.invoke(billerDisputes) : this.api.invoke(opsDisputes, {});
    request.subscribe((page) => this.disputes.set(page.items));
  }
}

/** /disputes/:id: the thread, replies (staff choose shared or internal) and the resolution. */
@Component({
  selector: 'app-dispute-detail',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Banner, IndianDatePipe],
  template: `
    <a [routerLink]="isBiller() ? '/biller/disputes' : '/disputes'">← Disputes</a>
    @if (d(); as d) {
      <h1>{{ d.reason }} <span class="c-state">{{ d.status }}</span></h1>
      <p>{{ d.description }}</p>
      <p class="c-muted">Payment {{ d.payment_id }} · raised by {{ d.raised_by_role }} · {{ d.created_at | indianDate }}</p>
      @if (d.resolution) { <ui-banner kind="info">Resolution: {{ d.resolution }}</ui-banner> }
      @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
      <ol class="thread">
        @for (c of d.comments; track c.id) {
          <li class="c-card"><strong>{{ c.author_role }}</strong> <span class="c-muted">{{ c.created_at | indianDate }}</span>
            @if (c.visibility === 'INTERNAL') { <span class="c-state">internal</span> }
            <p>{{ c.body }}</p></li>
        }
      </ol>
      @if (d.status !== 'RESOLVED' && d.status !== 'REJECTED') {
        <div class="bp-field"><label for="reply">Reply</label><textarea id="reply" rows="3" [(ngModel)]="reply"></textarea></div>
        <div class="c-actions">
          <button class="bp-button primary" type="button" (click)="send(false)" [disabled]="!reply">Send{{ isBiller() ? '' : ' to customer' }}</button>
          @if (!isBiller()) {
            <button class="bp-button" type="button" (click)="send(true)" [disabled]="!reply">Internal note</button>
          }
        </div>
        @if (!isBiller()) {
          <h2>Close the dispute</h2>
          <div class="bp-field"><label for="resolution">Resolution (required)</label><input id="resolution" [(ngModel)]="resolution" /></div>
          <div class="c-actions">
            <button class="bp-button" type="button" (click)="close('RESOLVED')" [disabled]="!resolution">Resolve</button>
            <button class="bp-button" type="button" (click)="close('REJECTED')" [disabled]="!resolution">Reject</button>
          </div>
        }
      }
    } @else { <p role="status">Loading…</p> }
  `,
  styles: `.thread { list-style: none; padding: 0; display: grid; gap: var(--bp-space-2); } .thread p { margin: var(--bp-space-1) 0 0; }`,
})
export class DisputeDetail implements OnInit {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  readonly id = input.required<string>();
  protected readonly d = signal<Dispute | null>(null);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly isBiller = computed(() => this.session.user()?.role === 'BILLER_USER');
  protected reply = '';
  protected resolution = '';

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    (this.isBiller() ? this.api.invoke(billerDispute, { id: this.id() }) : this.api.invoke(opsDispute, { id: this.id() }))
      .subscribe({ next: (d) => this.d.set(d), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }

  protected send(internal: boolean): void {
    const request = this.isBiller()
      ? this.api.invoke(billerCommentDispute, { id: this.id(), body: { body: this.reply } })
      : this.api.invoke(opsCommentDispute, { id: this.id(), body: { body: this.reply, visibility: internal ? 'INTERNAL' : 'CUSTOMER' } });
    request.subscribe({ next: (d) => { this.d.set(d); this.reply = ''; }, error: (e: unknown) => this.error.set(friendlyError(e)) });
  }

  protected close(status: 'RESOLVED' | 'REJECTED'): void {
    this.api.invoke(opsResolveDispute, { id: this.id(), body: { status, resolution: this.resolution } })
      .subscribe({ next: (d) => this.d.set(d), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}
