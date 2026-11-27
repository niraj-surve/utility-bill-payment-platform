import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideApiConfiguration } from 'api-client';
import { Login } from './login';

describe('Login', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [Login],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(), provideApiConfiguration('/api/v1')],
    });
    backend = TestBed.inject(HttpTestingController);
  });

  async function render(returnUrl?: string) {
    const fixture = TestBed.createComponent(Login);
    if (returnUrl) {
      fixture.componentRef.setInput('returnUrl', returnUrl);
    }
    await fixture.whenStable();
    return fixture;
  }

  async function signIn(fixture: Awaited<ReturnType<typeof render>>) {
    const page = fixture.nativeElement as HTMLElement;
    const type = (selector: string, value: string) => {
      const input = page.querySelector<HTMLInputElement>(selector)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    type('#email', 'asha@example.com');
    type('#password', 'correct horse battery');
    page.querySelector<HTMLButtonElement>('button[type=submit]')!.click();
    await fixture.whenStable();
  }

  it('shows the friendly message for wrong credentials, never the server text', async () => {
    const fixture = await render();
    await signIn(fixture);

    backend.expectOne('/api/v1/auth/login').flush(
      { code: 'INVALID_CREDENTIALS', detail: 'server wording', status: 401, title: 'x', type: 'x', trace_id: 'abc123' },
      { status: 401, statusText: 'Unauthorized' },
    );
    await fixture.whenStable();

    const alert = (fixture.nativeElement as HTMLElement).querySelector('[role=alert]')!;
    expect(alert.textContent).toContain('The email or password is not right');
    expect(alert.textContent).toContain('abc123');
    expect((fixture.nativeElement as HTMLElement).querySelector('button[type=submit]')!.hasAttribute('disabled')).toBe(false);
  });

  it('asks for both fields before calling the API', async () => {
    const fixture = await render();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('button[type=submit]')!.click();
    await fixture.whenStable();

    backend.expectNone('/api/v1/auth/login');
    expect((fixture.nativeElement as HTMLElement).querySelectorAll('.bp-field-error').length).toBe(2);
  });

  it('never follows a returnUrl to another site', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const fixture = await render('//evil.example.com');
    await signIn(fixture);

    backend.expectOne('/api/v1/auth/login').flush({ access_token: 'a.e30.c', token_type: 'Bearer', expires_in: 900 });

    expect(navigate).toHaveBeenCalledWith('/accounts');
  });
});
