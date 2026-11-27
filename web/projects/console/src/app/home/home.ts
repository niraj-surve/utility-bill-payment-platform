import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { Session } from 'api-client';
import { BillerHome } from '../biller/biller';
import { Dashboard } from '../dashboard/dashboard';

/** The console's landing page: the dashboard for staff, the biller's own overview for biller users. */
@Component({
  selector: 'app-home',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Dashboard, BillerHome],
  template: `@if (isBiller()) { <app-biller-home /> } @else { <app-dashboard /> }`,
})
export class Home {
  private readonly session = inject(Session);
  protected readonly isBiller = computed(() => this.session.user()?.role === 'BILLER_USER');
}
