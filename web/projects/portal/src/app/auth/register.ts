import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Banner } from 'ui';
import { FriendlyError, friendlyError } from '../core/problem';
import { Session } from '../core/session';

type Field = 'email' | 'phone' | 'password';

/** /register: create a customer account. The server checks the same rules again. */
@Component({
  selector: 'app-register',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, Banner],
  templateUrl: './register.html',
  styleUrl: './auth.scss',
})
export class Register {
  private readonly session = inject(Session);
  private readonly router = inject(Router);

  protected readonly submitting = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
    phone: ['', Validators.pattern(/^\+?[1-9][0-9]{9,14}$/)],
    password: ['', [Validators.required, Validators.minLength(10), Validators.maxLength(128)]],
  });

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    const { email, phone, password } = this.form.getRawValue();
    this.session.register(email, password, phone || undefined).subscribe({
      next: () => this.router.navigate(['/login'], { queryParams: { registered: 1 } }),
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.submitting.set(false);
      },
    });
  }

  /** A field shows an error if the browser-side check fails or the server rejected it. */
  protected fieldError(field: Field): string | null {
    const control = this.form.controls[field];
    if (control.touched && control.invalid) {
      return LOCAL_MESSAGES[field];
    }
    return this.error()?.fieldErrors[field] ? SERVER_MESSAGES[field] ?? this.error()!.fieldErrors[field] : null;
  }
}

const LOCAL_MESSAGES: Record<Field, string> = {
  email: 'Enter your email address, like name@example.com.',
  phone: 'Enter 10 to 15 digits, for example +919876543210. You can leave this empty.',
  password: 'Use at least 10 characters. A short sentence is easy to remember.',
};

const SERVER_MESSAGES: Partial<Record<Field, string>> = {
  password: 'This password is too common or too short. Choose something less predictable.',
};
