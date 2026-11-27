import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type BillStatus = 'UNPAID' | 'PAID' | 'OVERDUE';

const LOOK: Record<BillStatus, { word: string; icon: string; tone: string }> = {
  UNPAID: { word: 'Due', icon: '●', tone: 'info' },
  OVERDUE: { word: 'Overdue', icon: '!', tone: 'error' },
  PAID: { word: 'Paid', icon: '✓', tone: 'success' },
};

/** A bill's status as an icon plus a plain word, never colour alone. */
@Component({
  selector: 'ui-bill-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="badge" [class]="look().tone"><span aria-hidden="true">{{ look().icon }}</span> {{ look().word }}</span>`,
  styles: `
    .badge {
      display: inline-flex; align-items: center; gap: var(--bp-space-1);
      padding: 2px var(--bp-space-2); border-radius: 999px;
      font-size: var(--bp-size-xs); font-weight: 600; white-space: nowrap;
    }
    .info { color: var(--bp-info); background: var(--bp-info-bg); }
    .error { color: var(--bp-error); background: var(--bp-error-bg); }
    .success { color: var(--bp-success); background: var(--bp-success-bg); }
  `,
})
export class BillStatusBadge {
  readonly status = input.required<BillStatus>();
  protected readonly look = computed(() => LOOK[this.status()]);
}
