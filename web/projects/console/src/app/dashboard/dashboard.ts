import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, opsMetrics } from 'api-client';

type Metrics = {
  payments_by_state: Record<string, number>;
  success_rate_last24h: number;
  queue_depth: number;
  refunds_awaiting_approval: number;
  dead_jobs: number;
};

/** /: counts by state, success rate and queue depth (UI/UX Design: console dashboard). */
@Component({
  selector: 'app-dashboard',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <h1>Dashboard</h1>
    @if (m(); as m) {
      <div class="c-cards">
        <a class="c-card" routerLink="/queue"><div class="c-muted">Work queue</div><div class="value">{{ m.queue_depth }}</div></a>
        <a class="c-card" routerLink="/refunds"><div class="c-muted">Refunds awaiting approval</div><div class="value">{{ m.refunds_awaiting_approval }}</div></a>
        <div class="c-card"><div class="c-muted">Success rate (24 h)</div><div class="value">{{ rate() }}</div></div>
        <a class="c-card" routerLink="/jobs"><div class="c-muted">Dead jobs</div><div class="value">{{ m.dead_jobs }}</div></a>
      </div>
      <h2>Payments by state</h2>
      <table class="c-table">
        <thead><tr><th scope="col">State</th><th scope="col" class="num">Payments</th></tr></thead>
        <tbody>
          @for (row of states(); track row[0]) {
            <tr><td><a [routerLink]="['/payments']" [queryParams]="{ state: row[0] }"><span class="c-state">{{ row[0] }}</span></a></td><td class="num">{{ row[1] }}</td></tr>
          }
        </tbody>
      </table>
    } @else {
      <p role="status">Loading…</p>
    }
  `,
})
export class Dashboard implements OnInit {
  private readonly api = inject(Api);
  protected readonly m = signal<Metrics | null>(null);
  protected readonly states = computed(() => Object.entries(this.m()?.payments_by_state ?? {}));
  protected readonly rate = computed(() => `${Math.round((this.m()?.success_rate_last24h ?? 0) * 1000) / 10}%`);

  ngOnInit(): void {
    this.api.invoke(opsMetrics).subscribe((m) => this.m.set(m as Metrics));
  }
}
