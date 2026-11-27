import { ChangeDetectionStrategy, Component, OnInit, inject } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Session } from 'api-client';
import { UnreadCount } from '../notifications/unread-count';

/** The frame around every signed-in page: header, navigation and sign out. */
@Component({
  selector: 'app-shell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <a class="skip" href="#main">Skip to content</a>
    <header>
      <a class="brand" routerLink="/accounts">BillPay</a>
      <nav aria-label="Main">
        <a routerLink="/accounts" routerLinkActive="active" ariaCurrentWhenActive="page">My accounts</a>
        <a routerLink="/payments" routerLinkActive="active" ariaCurrentWhenActive="page">My payments</a>
        <a routerLink="/disputes" routerLinkActive="active" ariaCurrentWhenActive="page">Disputes</a>
        <a routerLink="/notifications" routerLinkActive="active" ariaCurrentWhenActive="page">
          Notifications
          @if (unread.count() > 0) { <span class="badge">{{ unread.count() }}<span class="visually-hidden"> unread</span></span> }
        </a>
      </nav>
      <button class="bp-button" type="button" (click)="signOut()">Sign out</button>
    </header>
    <main id="main" tabindex="-1"><router-outlet /></main>
  `,
  styles: `
    header {
      display: flex; align-items: center; gap: var(--bp-space-5);
      padding: var(--bp-space-3) var(--bp-space-5);
      background: var(--bp-surface); border-bottom: 1px solid var(--bp-border);
    }
    .brand { font-size: var(--bp-size-lg); font-weight: 700; text-decoration: none; color: var(--bp-text); }
    nav { flex: 1; display: flex; gap: var(--bp-space-4); }
    nav a { text-decoration: none; padding: var(--bp-space-2) 0; }
    nav a.active { font-weight: 700; border-bottom: 2px solid var(--bp-primary); }
    .badge { display: inline-block; min-width: 1.25rem; padding: 0 6px; margin-left: 4px; border-radius: 999px;
             background: var(--bp-primary); color: var(--bp-on-primary); font-size: var(--bp-size-xs); text-align: center; }
    main { max-width: 960px; margin: 0 auto; padding: var(--bp-space-5) var(--bp-space-4); }
    .skip { position: absolute; left: -999px; }
    .skip:focus { left: var(--bp-space-2); top: var(--bp-space-2); background: var(--bp-surface); padding: var(--bp-space-2); }
  `,
})
export class Shell implements OnInit {
  private readonly session = inject(Session);
  private readonly router = inject(Router);
  protected readonly unread = inject(UnreadCount);

  ngOnInit(): void {
    this.unread.refresh();
  }

  protected signOut(): void {
    this.session.logout().subscribe(() => this.router.navigateByUrl('/login'));
  }
}
