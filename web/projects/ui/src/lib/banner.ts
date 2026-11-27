import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type BannerKind = 'info' | 'success' | 'warning' | 'error';

const ICONS: Record<BannerKind, string> = { info: 'ℹ', success: '✓', warning: '!', error: '✕' };

/**
 * An inline message for something that needs attention (UI/UX Design: Feedback). The meaning is
 * carried by an icon and words, not colour alone, and screen readers announce it: politely for
 * information, immediately for errors.
 */
@Component({
  selector: 'ui-banner',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="banner" [class]="kind()" [attr.role]="kind() === 'error' ? 'alert' : 'status'">
      <span class="icon" aria-hidden="true">{{ icon() }}</span>
      <div class="body"><ng-content /></div>
    </div>
  `,
  styles: `
    .banner {
      display: flex; gap: var(--bp-space-3); align-items: flex-start;
      padding: var(--bp-space-3) var(--bp-space-4);
      border-radius: var(--bp-radius); border: 1px solid currentColor;
      margin-bottom: var(--bp-space-4);
    }
    .icon {
      flex: none; width: 1.5rem; height: 1.5rem; border-radius: 50%;
      display: grid; place-items: center; font-weight: 700;
      border: 2px solid currentColor;
    }
    .body { color: var(--bp-text); }
    .info { color: var(--bp-info); background: var(--bp-info-bg); }
    .success { color: var(--bp-success); background: var(--bp-success-bg); }
    .warning { color: var(--bp-warning); background: var(--bp-warning-bg); }
    .error { color: var(--bp-error); background: var(--bp-error-bg); }
  `,
})
export class Banner {
  readonly kind = input<BannerKind>('info');
  protected readonly icon = computed(() => ICONS[this.kind()]);
}
