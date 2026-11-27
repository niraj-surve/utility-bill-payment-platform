import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideApiConfiguration } from '../generated';
import { authInterceptor } from './auth.interceptor';
import { Session } from './session';

/** A token whose claims say: user u1, role CUSTOMER. The signature is irrelevant in the browser. */
function token(name: string): string {
  const claims = btoa(JSON.stringify({ sub: 'u1', role: 'CUSTOMER', name }));
  return `header.${claims}.signature`;
}

describe('authInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let session: Session;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideApiConfiguration('/api/v1'),
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    session = TestBed.inject(Session);
  });

  afterEach(() => backend.verify());

  function signIn(): void {
    session.login('a@example.com', 'secret').subscribe();
    backend.expectOne('/api/v1/auth/login').flush({ access_token: token('first'), token_type: 'Bearer', expires_in: 900 });
  }

  it('adds the access token to API calls', () => {
    signIn();
    http.get('/api/v1/me').subscribe();

    expect(backend.expectOne('/api/v1/me').request.headers.get('Authorization')).toBe(`Bearer ${token('first')}`);
  });

  it('never sends the token to the sign-in endpoints', () => {
    session.login('a@example.com', 'secret').subscribe();

    const login = backend.expectOne('/api/v1/auth/login');
    expect(login.request.headers.has('Authorization')).toBe(false);
    expect(login.request.headers.get('X-Client')).toBe('web');
    login.flush({ access_token: token('first'), token_type: 'Bearer', expires_in: 900 });
  });

  it('refreshes once on 401 and repeats the request with the new token', () => {
    signIn();
    let body: unknown;
    http.get('/api/v1/me').subscribe((b) => (body = b));

    backend.expectOne('/api/v1/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    const refresh = backend.expectOne('/api/v1/auth/refresh');
    expect(refresh.request.headers.get('X-Client')).toBe('web');
    refresh.flush({ access_token: token('second'), token_type: 'Bearer', expires_in: 900 });

    const retried = backend.expectOne('/api/v1/me');
    expect(retried.request.headers.get('Authorization')).toBe(`Bearer ${token('second')}`);
    retried.flush({ email: 'a@example.com' });
    expect(body).toEqual({ email: 'a@example.com' });
  });

  it('shares one refresh between requests that fail together', () => {
    signIn();
    http.get('/api/v1/me').subscribe();
    http.get('/api/v1/billers').subscribe();

    backend.expectOne('/api/v1/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/v1/billers').flush(null, { status: 401, statusText: 'Unauthorized' });

    // One refresh only: a refresh token works once, and using it twice would end the session.
    backend.expectOne('/api/v1/auth/refresh').flush({ access_token: token('second'), token_type: 'Bearer', expires_in: 900 });
    backend.expectOne('/api/v1/me').flush({});
    backend.expectOne('/api/v1/billers').flush({});
  });

  it('goes to the sign-in page when the session cannot be renewed', () => {
    signIn();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    http.get('/api/v1/me').subscribe({ error: () => undefined });

    backend.expectOne('/api/v1/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    backend.expectOne('/api/v1/auth/refresh').flush(null, { status: 401, statusText: 'Unauthorized' });

    expect(session.signedIn()).toBe(false);
    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { expired: 1 } });
  });
});
