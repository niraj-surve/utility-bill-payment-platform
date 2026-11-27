import { Injectable, computed, inject, signal } from '@angular/core';
import { Api, TokenResponse, login, logout, refresh, register } from '../generated';
import { Observable, catchError, finalize, map, of, shareReplay, tap } from 'rxjs';

/** What the portal needs to know about the signed-in user, read from the access token. */
export interface SignedInUser {
  id: string;
  role: string;
}

/**
 * Who is signed in. Follows the Security Design's token rules:
 * - the access token (15 minutes) lives only in memory, in a signal, never in localStorage,
 *   where any script on the page could read it;
 * - the refresh token is an HttpOnly cookie the browser holds and sends to /api/v1/auth
 *   by itself; this code never sees it.
 * After a page reload the memory is empty, so {@link restore} asks for a new access token
 * using the cookie: signed in again without typing a password.
 */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly api = inject(Api);
  private readonly token = signal<string | null>(null);
  private refreshing$: Observable<boolean> | null = null;

  readonly user = computed<SignedInUser | null>(() => {
    const token = this.token();
    return token ? decodeUser(token) : null;
  });
  readonly signedIn = computed(() => this.user() !== null);

  accessToken(): string | null {
    return this.token();
  }

  login(email: string, password: string): Observable<void> {
    return this.api
      .invoke(login, { 'X-Client': 'web', body: { email, password } })
      .pipe(map((tokens) => this.accept(tokens)));
  }

  register(email: string, password: string, phone?: string): Observable<void> {
    return this.api
      .invoke(register, { body: { email, password, ...(phone ? { phone } : {}) } })
      .pipe(map(() => undefined));
  }

  /**
   * Swaps the refresh cookie for a new access token. Several requests failing at once share one
   * refresh call, because each refresh token works only once and a second use would sign the
   * user out (Security Design: reuse revokes the family).
   */
  refresh(): Observable<boolean> {
    if (!this.refreshing$) {
      this.refreshing$ = this.api.invoke(refresh, { 'X-Client': 'web' }).pipe(
        map((tokens) => {
          this.accept(tokens);
          return true;
        }),
        catchError(() => {
          this.token.set(null);
          return of(false);
        }),
        finalize(() => (this.refreshing$ = null)),
        shareReplay(1),
      );
    }
    return this.refreshing$;
  }

  /** At start-up: quietly sign back in if the browser still holds a valid refresh cookie. */
  restore(): Observable<boolean> {
    return this.refresh();
  }

  logout(): Observable<void> {
    return this.api.invoke(logout, { 'X-Client': 'web' }).pipe(
      catchError(() => of(undefined)), // signing out locally matters most
      tap(() => this.token.set(null)),
      map(() => undefined),
    );
  }

  /** Forgets the access token, for example when the refresh cookie has expired. */
  clear(): void {
    this.token.set(null);
  }

  private accept(tokens: TokenResponse): void {
    this.token.set(tokens.access_token);
  }
}

/** The JWT's middle part is base64url JSON. Reading it is fine; only the server verifies it. */
export function decodeUser(token: string): SignedInUser | null {
  try {
    const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const claims = JSON.parse(atob(payload)) as { sub?: string; role?: string };
    return claims.sub && claims.role ? { id: claims.sub, role: claims.role } : null;
  } catch {
    return null;
  }
}
