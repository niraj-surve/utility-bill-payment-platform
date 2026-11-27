import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Session } from 'api-client';

/** Roles that use the console. Customers use the portal instead. */
export const CONSOLE_ROLES = ['OPERATOR', 'SUPERVISOR', 'BILLER_USER'];

/**
 * Only staff and biller users may open console pages. As in the portal, this only decides what
 * to show; the API checks the role again on every request.
 */
export const staffGuard: CanActivateFn = (_route, state) => {
  const role = inject(Session).user()?.role;
  if (role && CONSOLE_ROLES.includes(role)) {
    return true;
  }
  return inject(Router).createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};
