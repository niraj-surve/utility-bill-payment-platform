import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, switchMap, throwError } from 'rxjs';
import { Session } from './session';

/** The sign-in endpoints work without an access token, and must not trigger a refresh. */
const AUTH_PATHS = ['/auth/login', '/auth/register', '/auth/refresh'];

/**
 * Every API call goes through here (UI/UX Design: API access):
 * 1. adds "Authorization: Bearer <access token>";
 * 2. if the API answers 401 (the 15-minute token expired), refreshes the token once and
 *    repeats the request;
 * 3. if refreshing fails too, the session is over: go to the sign-in page.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const session = inject(Session);
  const router = inject(Router);

  if (!request.url.includes('/api/') || AUTH_PATHS.some((path) => request.url.includes(path))) {
    return next(request);
  }

  return next(withToken(request, session.accessToken())).pipe(
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401) {
        return throwError(() => error);
      }
      return session.refresh().pipe(
        switchMap((refreshed) => {
          if (!refreshed) {
            router.navigate(['/login'], { queryParams: { expired: 1 } });
            return throwError(() => error);
          }
          return next(withToken(request, session.accessToken()));
        }),
      );
    }),
  );
};

function withToken(request: HttpRequest<unknown>, token: string | null): HttpRequest<unknown> {
  return token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request;
}
