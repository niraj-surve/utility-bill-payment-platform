import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { FriendlyError, Session, friendlyError } from 'api-client';
import { Banner } from 'ui';
import { CONSOLE_ROLES } from '../core/staff.guard';

/** /login: sign-in for back-office staff and biller users. There is no self-registration here. */
@Component({
  selector: 'app-login',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, Banner],
  template: `
    <main class="auth">
      <div class="bp-card">
        <h1>BillPay Console</h1>
        <p class="bp-hint">For BillPay staff and biller partners. Accounts are created by a supervisor.</p>

        @if (expired()) { <ui-banner kind="info">Your session ended. Please sign in again.</ui-banner> }
        @if (notStaff()) {
          <ui-banner kind="info">This console is for BillPay staff and billers. Customers can sign in on the BillPay portal.</ui-banner>
        }
        @if (error(); as e) {
          <ui-banner kind="error">
            {{ e.message }}
            @if (e.traceId) { <details><summary>Details</summary>Reference: {{ e.traceId }}</details> }
          </ui-banner>
        }

        <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
          <div class="bp-field">
            <label for="email">Work email</label>
            <input id="email" type="email" formControlName="email" autocomplete="username"
                   [attr.aria-invalid]="invalid('email')" aria-describedby="email-error" />
            @if (invalid('email')) { <span id="email-error" class="bp-field-error">Enter your work email address.</span> }
          </div>
          <div class="bp-field">
            <label for="password">Password</label>
            <input id="password" type="password" formControlName="password" autocomplete="current-password"
                   [attr.aria-invalid]="invalid('password')" aria-describedby="password-error" />
            @if (invalid('password')) { <span id="password-error" class="bp-field-error">Enter your password.</span> }
          </div>
          <button class="bp-button primary block" type="submit" [disabled]="submitting()">
            {{ submitting() ? 'Signing in…' : 'Sign in' }}
          </button>
        </form>
      </div>
    </main>
  `,
  styles: `
    .auth { max-width: 420px; margin: var(--bp-space-7) auto; padding: 0 var(--bp-space-4); }
    details { margin-top: var(--bp-space-2); font-size: var(--bp-size-xs); color: var(--bp-text-muted); }
  `,
})
export class Login {
  private readonly session = inject(Session);
  private readonly router = inject(Router);

  readonly returnUrl = input<string>();
  readonly expired = input<string>();

  protected readonly submitting = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly notStaff = signal(false);

  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', Validators.required],
  });

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    this.notStaff.set(false);
    const { email, password } = this.form.getRawValue();
    this.session.login(email, password).subscribe({
      next: () => {
        if (!CONSOLE_ROLES.includes(this.session.user()?.role ?? '')) {
          // A customer signed in here by mistake: end that session and point them to the portal.
          this.session.logout().subscribe();
          this.notStaff.set(true);
          this.submitting.set(false);
          return;
        }
        this.router.navigateByUrl(this.safeReturnUrl());
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.submitting.set(false);
      },
    });
  }

  protected invalid(field: 'email' | 'password'): boolean {
    const control = this.form.controls[field];
    return control.invalid && control.touched;
  }

  private safeReturnUrl(): string {
    const url = this.returnUrl();
    return url && url.startsWith('/') && !url.startsWith('//') ? url : '/';
  }
}
