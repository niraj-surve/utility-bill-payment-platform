import { ChangeDetectionStrategy, Component } from '@angular/core';

/** /accounts: the customer's linked biller accounts. Filled in by the next step. */
@Component({
  selector: 'app-accounts',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h1>My accounts</h1>
    <p>You are signed in. Your linked biller accounts will appear here.</p>
  `,
})
export class Accounts {}
