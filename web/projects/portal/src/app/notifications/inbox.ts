import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, FriendlyError, Notification, friendlyError, listNotifications, markNotificationRead } from 'api-client';
import { Banner, IndianDatePipe } from 'ui';
import { UnreadCount } from './unread-count';

/** /notifications: the in-app inbox, newest first. Opening a message marks it read. */
@Component({
  selector: 'app-inbox',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Banner, IndianDatePipe],
  template: `
    <div class="title-row">
      <h1>Notifications</h1>
      <a routerLink="/settings/reminders">Reminder settings</a>
    </div>
    @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
    @if (items().length === 0 && !loading()) {
      <div class="bp-card">No messages yet. We will tell you here when a payment completes or a bill is due.</div>
    }
    <ul class="list">
      @for (n of items(); track n.id) {
        <li class="bp-card" [class.unread]="!n.read">
          <button type="button" class="open" (click)="open(n)">
            <span class="title">@if (!n.read) { <span class="visually-hidden">Unread: </span> }{{ n.title }}</span>
            <span class="body">{{ n.body }}</span>
            <span class="bp-hint">{{ n.created_at | indianDate }}</span>
          </button>
        </li>
      }
    </ul>
    @if (nextCursor()) {
      <button class="bp-button" type="button" (click)="load()" [disabled]="loading()">Load more</button>
    }
  `,
  styles: `
    .title-row { display: flex; justify-content: space-between; align-items: baseline; }
    .list { list-style: none; padding: 0; display: grid; gap: var(--bp-space-3); }
    .unread { border-left: 4px solid var(--bp-primary); }
    .open { all: unset; cursor: pointer; display: grid; gap: var(--bp-space-1); width: 100%; }
    .open:focus-visible { outline: 2px solid var(--bp-focus); outline-offset: 4px; }
    .title { font-weight: 700; }
  `,
})
export class Inbox implements OnInit {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly unread = inject(UnreadCount);

  protected readonly items = signal<Notification[]>([]);
  protected readonly nextCursor = signal<string | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  ngOnInit(): void {
    this.load();
  }

  protected load(): void {
    this.loading.set(true);
    this.api.invoke(listNotifications, { limit: 20, cursor: this.nextCursor() ?? undefined }).subscribe({
      next: (page) => {
        this.items.update((existing) => [...existing, ...page.items]);
        this.nextCursor.set(page.next_cursor ?? null);
        this.unread.set(page.unread_count);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.loading.set(false);
      },
    });
  }

  protected open(n: Notification): void {
    if (!n.read) {
      this.api.invoke(markNotificationRead, { id: n.id }).subscribe(() => this.unread.refresh());
    }
    if (n.link) {
      this.router.navigateByUrl(n.link);
    }
  }
}
