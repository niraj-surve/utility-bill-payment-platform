import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Session } from 'api-client';

/**
 * Only signed-in customers may open portal pages; everyone else goes to the sign-in page and
 * returns to where they were afterwards. This only decides what to show: the API checks the
 * role again on every request, so hiding a page is never the real protection.
 */
export const customerGuard: CanActivateFn = (_route, state) => {
  const session = inject(Session);
  if (session.user()?.role === 'CUSTOMER') {
    return true;
  }
  return inject(Router).createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
};
