import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  Api, FriendlyError, ReconItem, ReconRun, Session, friendlyError, opsReconItems, opsReconRuns, opsResolveReconItem, opsTriggerRecon,
} from 'api-client';
import { Banner, IndianDatePipe } from 'ui';

/** /reconciliation: daily runs; supervisors can run a date (idempotent per date). */
@Component({
  selector: 'app-recon-runs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Banner, IndianDatePipe],
  template: `
    <h1>Reconciliation</h1>
    @if (isSupervisor()) {
      <div class="c-toolbar">
        <div class="bp-field"><label for="day">Date</label><input id="day" type="date" [(ngModel)]="day" /></div>
        <button class="bp-button primary" type="button" (click)="trigger()" [disabled]="!day">Run for this date</button>
      </div>
    }
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    <table class="c-table">
      <thead><tr><th scope="col">Date</th><th scope="col">Status</th><th scope="col" class="num">Payments</th><th scope="col" class="num">Mismatches</th><th scope="col">Started</th></tr></thead>
      <tbody>
        @for (r of runs(); track r.id) {
          <tr><td><a [routerLink]="['/reconciliation', r.id]">{{ r.run_date | indianDate }}</a></td><td>{{ r.status }}</td>
              <td class="num">{{ r.payment_count }}</td><td class="num">{{ r.mismatch_count }}</td><td>{{ r.started_at | indianDate }}</td></tr>
        } @empty { <tr><td colspan="5" class="c-muted">No runs yet. They run every night at 2 am.</td></tr> }
      </tbody>
    </table>
  `,
})
export class ReconRuns implements OnInit {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  protected readonly runs = signal<ReconRun[]>([]);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly isSupervisor = computed(() => this.session.user()?.role === 'SUPERVISOR');
  protected day = '';

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsReconRuns).subscribe((p) => this.runs.set(p.items));
  }

  protected trigger(): void {
    this.api.invoke(opsTriggerRecon, { body: { run_date: this.day } })
      .subscribe({ next: () => setTimeout(() => this.load(), 1500), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}

/** /reconciliation/:id: a run's items, mismatches first, each resolved or escalated with a note. */
@Component({
  selector: 'app-recon-items',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, Banner],
  template: `
    <a routerLink="/reconciliation">← Runs</a>
    <h1>Reconciliation items</h1>
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    <table class="c-table">
      <thead><tr><th scope="col">Result</th><th scope="col">Payment</th><th scope="col" class="num">Gateway</th><th scope="col" class="num">Ledger</th>
        <th scope="col" class="num">Biller</th><th scope="col">Status</th><th scope="col">Action</th></tr></thead>
      <tbody>
        @for (i of items(); track i.id) {
          <tr>
            <td><span class="c-state">{{ i.result }}</span><div class="c-muted">{{ i.detail }}</div></td>
            <td>@if (i.payment_id) { <a [routerLink]="['/payments', i.payment_id]">open</a> }</td>
            <td class="num">{{ i.gateway_amount }}</td><td class="num">{{ i.ledger_amount }}</td><td class="num">{{ i.biller_amount }}</td>
            <td>{{ i.status }}@if (i.resolution) { <div class="c-muted">{{ i.resolution }}</div> }</td>
            <td>@if (i.status === 'OPEN' || i.status === 'ESCALATED') {
              <input [(ngModel)]="notes[i.id]" placeholder="Note" aria-label="Note" />
              <button class="bp-button" type="button" (click)="resolve(i.id, 'RESOLVED')" [disabled]="!notes[i.id]">Resolve</button>
              @if (i.status === 'OPEN') { <button class="bp-button" type="button" (click)="resolve(i.id, 'ESCALATED')" [disabled]="!notes[i.id]">Escalate</button> }
            }</td>
          </tr>
        }
      </tbody>
    </table>
  `,
})
export class ReconItems implements OnInit {
  private readonly api = inject(Api);
  readonly id = input.required<string>();
  protected readonly items = signal<ReconItem[]>([]);
  protected readonly error = signal<FriendlyError | null>(null);
  protected notes: Record<string, string> = {};

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsReconItems, { id: this.id() }).subscribe((p) => this.items.set(p.items));
  }

  protected resolve(id: string, status: 'RESOLVED' | 'ESCALATED'): void {
    this.api.invoke(opsResolveReconItem, { id, body: { status, note: this.notes[id] } })
      .subscribe({ next: () => this.load(), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}
