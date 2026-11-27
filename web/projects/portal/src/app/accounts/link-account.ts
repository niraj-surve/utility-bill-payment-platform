import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, Biller, linkBillerAccount, listBillers } from 'api-client';
import { Banner } from 'ui';
import { FriendlyError, friendlyError } from '../core/problem';

/**
 * /accounts/new: choose a biller and enter the consumer number. The server asks the biller to
 * confirm the number before saving it, so a typo is caught here and not at payment time.
 */
@Component({
  selector: 'app-link-account',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, Banner],
  template: `
    <div class="narrow">
      <a routerLink="/accounts">← My accounts</a>
      <h1>Link an account</h1>

      @if (error(); as e) {
        @if (e.code !== 'CONSUMER_NOT_FOUND') {
          <ui-banner [kind]="e.code === 'ACCOUNT_ALREADY_LINKED' ? 'info' : 'error'">
            {{ e.message }}
            @if (e.code === 'ACCOUNT_ALREADY_LINKED') { <a routerLink="/accounts">See your accounts</a> }
            @if (e.traceId) { <details><summary>Details</summary>Reference: {{ e.traceId }}</details> }
          </ui-banner>
        }
      }

      <form class="bp-card" [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <div class="bp-field">
          <label for="biller">Biller</label>
          <select id="biller" formControlName="billerId" [attr.aria-invalid]="invalid('billerId')" aria-describedby="biller-error">
            <option value="" disabled>Choose your biller</option>
            @for (biller of activeBillers(); track biller.id) {
              <option [value]="biller.id">{{ biller.name }}</option>
            }
          </select>
          @if (invalid('billerId')) {
            <span id="biller-error" class="bp-field-error">Choose who sends you this bill.</span>
          }
        </div>

        <div class="bp-field">
          <label for="consumer">Consumer number</label>
          <input id="consumer" formControlName="consumerNumber" inputmode="numeric" autocomplete="off"
                 [attr.aria-invalid]="!!consumerError()" aria-describedby="consumer-hint consumer-error" />
          <span id="consumer-hint" class="bp-hint">Printed on your paper bill. Try 1000000001 with the mock biller.</span>
          @if (consumerError(); as message) {
            <span id="consumer-error" class="bp-field-error">{{ message }}</span>
          }
        </div>

        <div class="bp-field">
          <label for="nickname">Nickname <span class="bp-hint">(optional)</span></label>
          <input id="nickname" formControlName="nickname" placeholder="Home, Office…" maxlength="40" />
        </div>

        <button class="bp-button primary block" type="submit" [disabled]="submitting()">
          {{ submitting() ? 'Checking with your biller…' : 'Verify and link' }}
        </button>
      </form>
    </div>
  `,
  styles: `
    .narrow { max-width: 520px; }
    h1 { margin-top: var(--bp-space-3); }
    details { margin-top: var(--bp-space-2); font-size: var(--bp-size-xs); color: var(--bp-text-muted); }
  `,
})
export class LinkAccount implements OnInit {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  protected readonly billers = signal<Biller[]>([]);
  protected readonly activeBillers = computed(() => this.billers().filter((b) => b.status === 'ACTIVE'));
  protected readonly submitting = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);

  protected readonly form = inject(NonNullableFormBuilder).group({
    billerId: ['', Validators.required],
    consumerNumber: ['', [Validators.required, Validators.pattern(/^[A-Za-z0-9 -]{4,30}$/)]],
    nickname: ['', Validators.maxLength(40)],
  });

  ngOnInit(): void {
    this.api.invoke(listBillers).subscribe({
      next: (list) => {
        this.billers.set(list.items);
        if (this.activeBillers().length === 1) {
          this.form.controls.billerId.setValue(this.activeBillers()[0].id);   // one choice: pre-select it
        }
      },
      error: (e: unknown) => this.error.set(friendlyError(e)),
    });
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.submitting.set(true);
    this.error.set(null);
    const { billerId, consumerNumber, nickname } = this.form.getRawValue();
    this.api
      .invoke(linkBillerAccount, { body: { biller_id: billerId, consumer_number: consumerNumber, nickname: nickname || undefined } })
      .subscribe({
        next: (account) => this.router.navigate(['/accounts', account.id, 'bills']),
        error: (e: unknown) => {
          this.error.set(friendlyError(e));
          this.submitting.set(false);
        },
      });
  }

  protected invalid(field: 'billerId' | 'consumerNumber'): boolean {
    const control = this.form.controls[field];
    return control.invalid && control.touched;
  }

  /** The biller's "not found" belongs next to the field the customer needs to fix. */
  protected consumerError(): string | null {
    if (this.invalid('consumerNumber')) {
      return 'Enter 4 to 30 letters or digits, exactly as printed on your bill.';
    }
    const e = this.error();
    if (e?.code === 'CONSUMER_NOT_FOUND') {
      return e.message;
    }
    return e?.fieldErrors['consumer_number'] ?? null;
  }
}
