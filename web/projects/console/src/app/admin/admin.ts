import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  Api, FriendlyError, OpsBiller, OpsUser, Role, Session, friendlyError, opsAudit, opsBillers, opsCreateUser, opsDeadLetters, opsJobs,
  opsRetryJob, opsSetBillerStatus, opsSetUserStatus, opsUsers,
} from 'api-client';
import { Banner, IndianDatePipe } from 'ui';

/** /billers: status and circuit breaker of each biller; supervisors enable or disable. */
@Component({
  selector: 'app-billers',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Banner],
  template: `
    <h1>Billers</h1>
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    <table class="c-table">
      <thead><tr><th scope="col">Biller</th><th scope="col">Category</th><th scope="col">Status</th><th scope="col">Circuit breaker</th><th scope="col"></th></tr></thead>
      <tbody>
        @for (b of billers(); track b.id) {
          <tr><td>{{ b.name }}</td><td>{{ b.category }}</td><td><span class="c-state">{{ b.status }}</span></td>
            <td><span class="c-state">{{ b.breaker_state }}</span></td>
            <td>@if (isSupervisor()) {
              <button class="bp-button" type="button" (click)="toggle(b)">{{ b.status === 'ACTIVE' ? 'Disable' : 'Enable' }}</button>
            }</td></tr>
        }
      </tbody>
    </table>
  `,
})
export class Billers implements OnInit {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  protected readonly billers = signal<OpsBiller[]>([]);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly isSupervisor = computed(() => this.session.user()?.role === 'SUPERVISOR');

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsBillers).subscribe((p) => this.billers.set(p.items));
  }

  protected toggle(b: OpsBiller): void {
    this.api.invoke(opsSetBillerStatus, { id: b.id, body: { status: b.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE' } })
      .subscribe({ next: () => this.load(), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }
}

/** /users: supervisors find, create and lock or deactivate accounts. */
@Component({
  selector: 'app-users',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, Banner, IndianDatePipe],
  template: `
    <h1>Users</h1>
    @if (message(); as m) { <ui-banner kind="success">{{ m }}</ui-banner> }
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    <div class="c-toolbar">
      <div class="bp-field"><label for="q">Email contains</label><input id="q" [(ngModel)]="query" /></div>
      <button class="bp-button" type="button" (click)="load()">Search</button>
    </div>
    <table class="c-table">
      <thead><tr><th scope="col">Email</th><th scope="col">Role</th><th scope="col">Status</th><th scope="col">Created</th><th scope="col"></th></tr></thead>
      <tbody>
        @for (u of users(); track u.id) {
          <tr><td>{{ u.email }}</td><td>{{ u.role }}</td><td><span class="c-state">{{ u.status }}</span></td><td>{{ u.created_at | indianDate }}</td>
            <td>@if (u.status !== 'DEACTIVATED') {
              <button class="bp-button" type="button" (click)="setStatus(u, u.status === 'LOCKED' ? 'ACTIVE' : 'LOCKED')">{{ u.status === 'LOCKED' ? 'Unlock' : 'Lock' }}</button>
              <button class="bp-button" type="button" (click)="setStatus(u, 'DEACTIVATED')">Deactivate</button>
            }</td></tr>
        }
      </tbody>
    </table>
    <h2>Create a staff or biller account</h2>
    <div class="c-toolbar">
      <div class="bp-field"><label for="email">Email</label><input id="email" type="email" [(ngModel)]="email" /></div>
      <div class="bp-field"><label for="role">Role</label>
        <select id="role" [(ngModel)]="role"><option value="OPERATOR">Operator</option><option value="SUPERVISOR">Supervisor</option>
          <option value="BILLER_USER">Biller user</option></select></div>
      @if (role === 'BILLER_USER') {
        <div class="bp-field"><label for="biller">Biller id</label><input id="biller" [(ngModel)]="billerId" /></div>
      }
      <div class="bp-field"><label for="pw">First password</label><input id="pw" type="password" [(ngModel)]="password" autocomplete="new-password" /></div>
      <button class="bp-button primary" type="button" (click)="create()" [disabled]="!email || !password">Create</button>
    </div>
  `,
})
export class Users implements OnInit {
  private readonly api = inject(Api);
  protected readonly users = signal<OpsUser[]>([]);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly message = signal<string | null>(null);
  protected query = '';
  protected email = '';
  protected role: Role = 'OPERATOR';
  protected billerId = '';
  protected password = '';

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.api.invoke(opsUsers, { email: this.query || undefined }).subscribe((p) => this.users.set(p.items));
  }

  protected setStatus(u: OpsUser, status: 'ACTIVE' | 'LOCKED' | 'DEACTIVATED'): void {
    if (status === 'DEACTIVATED' && !confirm(`Deactivate ${u.email}? This cannot be undone: their email and phone are removed.`)) {
      return;
    }
    this.api.invoke(opsSetUserStatus, { id: u.id, body: { status } })
      .subscribe({ next: () => this.load(), error: (e: unknown) => this.error.set(friendlyError(e)) });
  }

  protected create(): void {
    this.error.set(null);
    this.api.invoke(opsCreateUser, { body: { email: this.email, role: this.role, initial_password: this.password,
      ...(this.role === 'BILLER_USER' ? { biller_id: this.billerId } : {}) } })
      .subscribe({
        next: (u) => { this.message.set(`Created ${u.email}.`); this.email = ''; this.password = ''; this.load(); },
        error: (e: unknown) => this.error.set(friendlyError(e)),
      });
  }
}

/** /audit: who did what (supervisors). */
@Component({
  selector: 'app-audit',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, IndianDatePipe],
  template: `
    <h1>Audit trail</h1>
    <div class="c-toolbar">
      <div class="bp-field"><label for="type">Entity type</label>
        <select id="type" [(ngModel)]="type"><option value="">Any</option>
          @for (t of types; track t) { <option [value]="t">{{ t }}</option> }</select></div>
      <div class="bp-field"><label for="eid">Entity id</label><input id="eid" [(ngModel)]="entityId" /></div>
      <div class="bp-field"><label for="actor">Actor id</label><input id="actor" [(ngModel)]="actor" /></div>
      <button class="bp-button primary" type="button" (click)="load()">Search</button>
    </div>
    <table class="c-table">
      <thead><tr><th scope="col">When</th><th scope="col">Actor</th><th scope="col">Action</th><th scope="col">Entity</th><th scope="col">Detail</th></tr></thead>
      <tbody>
        @for (a of rows(); track a.id) {
          <tr><td>{{ a.at | indianDate }}</td><td>{{ a.actor_role }}<div class="c-muted">{{ a.actor_id }}</div></td><td>{{ a.action }}</td>
            <td>{{ a.entity_type }}<div class="c-muted">{{ a.entity_id }}</div></td><td><pre class="c-pre">{{ a.detail }}</pre></td></tr>
        }
      </tbody>
    </table>
  `,
})
export class Audit implements OnInit {
  private readonly api = inject(Api);
  protected readonly types = ['PAYMENT', 'REFUND', 'DISPUTE', 'USER', 'BILLER', 'RECON_ITEM', 'RECON_RUN', 'LOGIN'];
  protected readonly rows = signal<{ id: number; at: string; actor_id: string; actor_role: string; action: string;
    entity_type: string; entity_id: string; detail: string }[]>([]);
  protected type = '';
  protected entityId = '';
  protected actor = '';

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.api.invoke(opsAudit, { entity_type: this.type || undefined, entity_id: this.entityId || undefined, actor: this.actor || undefined })
      .subscribe((p) => this.rows.set(p.items));
  }
}

/** /jobs: dead background jobs (with retry) and dead-lettered Kafka records. */
@Component({
  selector: 'app-jobs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IndianDatePipe],
  template: `
    <h1>Jobs and dead letters</h1>
    <h2>Dead jobs</h2>
    <table class="c-table">
      <thead><tr><th scope="col">Type</th><th scope="col">Key</th><th scope="col">Attempts</th><th scope="col">Last error</th><th scope="col"></th></tr></thead>
      <tbody>
        @for (j of jobs(); track j.id) {
          <tr><td>{{ j.type }}</td><td>{{ j.dedupe_key }}</td><td>{{ j.attempts }}/{{ j.max_attempts }}</td>
            <td class="c-muted">{{ j.last_error }}</td><td><button class="bp-button" type="button" (click)="retry(j.id)">Retry</button></td></tr>
        } @empty { <tr><td colspan="5" class="c-muted">No dead jobs.</td></tr> }
      </tbody>
    </table>
    <h2>Kafka dead letters</h2>
    <table class="c-table">
      <thead><tr><th scope="col">Received</th><th scope="col">Topic</th><th scope="col">Error</th><th scope="col">Record</th></tr></thead>
      <tbody>
        @for (d of letters(); track d.id) {
          <tr><td>{{ d.received_at | indianDate }}</td><td>{{ d.topic }}</td><td class="c-muted">{{ d.error }}</td><td><pre class="c-pre">{{ d.value }}</pre></td></tr>
        } @empty { <tr><td colspan="4" class="c-muted">No dead letters.</td></tr> }
      </tbody>
    </table>
  `,
})
export class Jobs implements OnInit {
  private readonly api = inject(Api);
  protected readonly jobs = signal<{ id: string; type: string; dedupe_key: string; attempts: number; max_attempts: number; last_error?: string | null }[]>([]);
  protected readonly letters = signal<{ id: string; topic: string; error?: string | null; value: string; received_at: string }[]>([]);

  ngOnInit(): void {
    this.load();
  }

  private load(): void {
    this.api.invoke(opsJobs, { status: 'DEAD' }).subscribe((p) => this.jobs.set(p.items));
    this.api.invoke(opsDeadLetters, {}).subscribe((p) => this.letters.set(p.items));
  }

  protected retry(id: string): void {
    this.api.invoke(opsRetryJob, { id }).subscribe(() => this.load());
  }
}
