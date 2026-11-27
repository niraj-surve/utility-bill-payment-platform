import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Session } from 'api-client';

interface NavItem {
  label: string;
  path: string;
  roles: string[];
}

/**
 * Persistent left navigation and a wide work area (UI/UX Design: Layout). Each role sees only its
 * own areas; supervisor-only items are hidden from operators, and the API enforces the same rule.
 */
const STAFF = ['OPERATOR', 'SUPERVISOR'];
const NAV: NavItem[] = [
  { label: 'Dashboard', path: '/', roles: STAFF },
  { label: 'Work queue', path: '/queue', roles: STAFF },
  { label: 'Payments', path: '/payments', roles: STAFF },
  { label: 'Refund approvals', path: '/refunds', roles: STAFF },
  { label: 'Disputes', path: '/disputes', roles: STAFF },
  { label: 'Reconciliation', path: '/reconciliation', roles: STAFF },
  { label: 'Billers', path: '/billers', roles: STAFF },
  { label: 'Jobs', path: '/jobs', roles: STAFF },
  { label: 'Users', path: '/users', roles: ['SUPERVISOR'] },
  { label: 'Audit trail', path: '/audit', roles: ['SUPERVISOR'] },
  { label: 'My biller', path: '/biller', roles: ['BILLER_USER'] },
  { label: 'Disputes', path: '/biller/disputes', roles: ['BILLER_USER'] },
];

const ROLE_NAMES: Record<string, string> = {
  OPERATOR: 'Operator',
  SUPERVISOR: 'Supervisor',
  BILLER_USER: 'Biller partner',
};

@Component({
  selector: 'app-shell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <a class="skip" href="#main">Skip to content</a>
    <div class="layout">
      <aside>
        <div class="brand">BillPay Console</div>
        <div class="bp-hint role">{{ roleName() }}</div>
        <nav aria-label="Main">
          @for (item of nav(); track item.path) {
            <a [routerLink]="item.path" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: item.path === '/' }"
               ariaCurrentWhenActive="page">{{ item.label }}</a>
          }
        </nav>
        <button class="bp-button signout" type="button" (click)="signOut()">Sign out</button>
      </aside>
      <main id="main" tabindex="-1"><router-outlet /></main>
    </div>
  `,
  styles: `
    .layout { display: grid; grid-template-columns: 220px 1fr; min-height: 100vh; }
    aside { background: var(--bp-surface); border-right: 1px solid var(--bp-border); padding: var(--bp-space-4); display: flex; flex-direction: column; gap: var(--bp-space-2); }
    .brand { font-weight: 700; font-size: var(--bp-size-md); }
    .role { margin-bottom: var(--bp-space-4); }
    nav { display: flex; flex-direction: column; gap: var(--bp-space-1); flex: 1; }
    nav a { padding: var(--bp-space-2) var(--bp-space-3); border-radius: var(--bp-radius); text-decoration: none; color: var(--bp-text); }
    nav a.active { background: var(--bp-info-bg); color: var(--bp-primary); font-weight: 700; }
    main { padding: var(--bp-space-5); }
    .skip { position: absolute; left: -999px; }
    .skip:focus { left: var(--bp-space-2); top: var(--bp-space-2); background: var(--bp-surface); padding: var(--bp-space-2); z-index: 1; }
  `,
})
export class Shell {
  private readonly session = inject(Session);
  private readonly router = inject(Router);

  protected readonly nav = computed(() => NAV.filter((item) => item.roles.includes(this.session.user()?.role ?? '')));
  protected readonly roleName = computed(() => ROLE_NAMES[this.session.user()?.role ?? ''] ?? '');

  protected signOut(): void {
    this.session.logout().subscribe(() => this.router.navigateByUrl('/login'));
  }
}
