import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Session } from 'api-client';

function roleGuard(roles: string[]): CanActivateFn {
  return () => {
    const role = inject(Session).user()?.role ?? '';
    return roles.includes(role) ? true : inject(Router).createUrlTree(['/']);
  };
}

/** Back-office pages: operators and supervisors. */
export const staffOnly = roleGuard(['OPERATOR', 'SUPERVISOR']);
/** Supervisor-only pages; the API refuses the same actions for operators. */
export const supervisorOnly = roleGuard(['SUPERVISOR']);
/** The biller area. */
export const billerOnly = roleGuard(['BILLER_USER']);
