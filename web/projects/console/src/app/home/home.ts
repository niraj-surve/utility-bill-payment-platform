import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { Session } from 'api-client';

/** The console's landing page. The operator dashboard and the biller area grow in phase 5. */
@Component({
  selector: 'app-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>Welcome</h1>
    @if (isBiller()) {
      <p>Your payments received, daily settlements and disputes will appear here.</p>
    } @else {
      <p>Payment counts, the work queue and reconciliation results will appear here.</p>
    }
  `,
})
export class Home {
  private readonly session = inject(Session);
  protected readonly isBiller = computed(() => this.session.user()?.role === 'BILLER_USER');
}
