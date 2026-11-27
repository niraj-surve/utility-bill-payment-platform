import { Injectable, inject, signal } from '@angular/core';
import { Api, listNotifications } from 'api-client';

/** The unread badge in the navigation, refreshed when the inbox changes and when the app opens. */
@Injectable({ providedIn: 'root' })
export class UnreadCount {
  private readonly api = inject(Api);
  readonly count = signal(0);

  set(count: number): void {
    this.count.set(count);
  }

  refresh(): void {
    this.api.invoke(listNotifications, { limit: 1 }).subscribe({ next: (page) => this.count.set(page.unread_count), error: () => {} });
  }
}
