import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Banner } from 'ui';
import { FriendlyError, friendlyError } from '../core/problem';
import { Session } from '../core/session';

/** /login: sign in with email and password. */
@Component({
  selector: 'app-login',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, Banner],
  templateUrl: './login.html',
  styleUrl: './auth.scss',
})
export class Login {
  private readonly session = inject(Session);
  private readonly router = inject(Router);

  /** Query parameters, bound by the router: where to go afterwards, and why we are here. */
  readonly returnUrl = input<string>();
  readonly expired = input<string>();
  readonly registered = input<string>();

  protected readonly submitting = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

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
    const { email, password } = this.form.getRawValue();
    this.session.login(email, password).subscribe({
      next: () => this.router.navigateByUrl(this.safeReturnUrl()),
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

  /** Only paths inside the portal, so a crafted link cannot send someone to another site. */
  private safeReturnUrl(): string {
    const url = this.returnUrl();
    return url && url.startsWith('/') && !url.startsWith('//') ? url : '/accounts';
  }
}
