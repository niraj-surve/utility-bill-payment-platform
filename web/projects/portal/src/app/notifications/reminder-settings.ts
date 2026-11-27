import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, FriendlyError, friendlyError, getNotificationPreferences, putNotificationPreferences } from 'api-client';
import { Banner } from 'ui';

/** /settings/reminders: the reminder switch and quiet hours (UI/UX Design: Reminders). */
@Component({
  selector: 'app-reminder-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, RouterLink, Banner],
  template: `
    <div class="narrow">
      <a routerLink="/notifications">← Notifications</a>
      <h1>Reminders</h1>
      @if (saved()) { <ui-banner kind="success">Saved.</ui-banner> }
      @if (error(); as e) { <ui-banner kind="error">{{ e.message }}</ui-banner> }
      <form class="bp-card" [formGroup]="form" (ngSubmit)="save()">
        <label class="switch">
          <input type="checkbox" formControlName="reminders_enabled" />
          Remind me before my bills are due
        </label>
        <p class="bp-hint">We remind you 3 days before, on the due date, and the day after if a bill is still unpaid.</p>
        <fieldset>
          <legend>Quiet hours</legend>
          <p class="bp-hint">No reminders arrive between these times; they wait until the quiet hours end.</p>
          <div class="times">
            <div class="bp-field"><label for="start">From</label><input id="start" type="time" formControlName="quiet_start" /></div>
            <div class="bp-field"><label for="end">Until</label><input id="end" type="time" formControlName="quiet_end" /></div>
          </div>
        </fieldset>
        <button class="bp-button primary" type="submit" [disabled]="saving()">{{ saving() ? 'Saving…' : 'Save' }}</button>
      </form>
    </div>
  `,
  styles: `
    .narrow { max-width: 520px; }
    .switch { display: flex; gap: var(--bp-space-2); align-items: center; font-weight: 600; min-height: var(--bp-touch-target); }
    fieldset { border: 0; padding: 0; margin: var(--bp-space-4) 0; }
    legend { font-weight: 700; }
    .times { display: flex; gap: var(--bp-space-4); }
  `,
})
export class ReminderSettings implements OnInit {
  private readonly api = inject(Api);
  private timeZone = 'Asia/Kolkata';

  protected readonly saving = signal(false);
  protected readonly saved = signal(false);
  protected readonly error = signal<FriendlyError | null>(null);
  protected readonly form = inject(NonNullableFormBuilder).group({
    reminders_enabled: true,
    quiet_start: '21:00',
    quiet_end: '08:00',
  });

  ngOnInit(): void {
    this.api.invoke(getNotificationPreferences).subscribe((p) => {
      this.timeZone = p.time_zone;
      this.form.setValue({ reminders_enabled: p.reminders_enabled, quiet_start: p.quiet_start, quiet_end: p.quiet_end });
    });
  }

  protected save(): void {
    this.saving.set(true);
    this.saved.set(false);
    this.error.set(null);
    this.api.invoke(putNotificationPreferences, { body: { ...this.form.getRawValue(), time_zone: this.timeZone } }).subscribe({
      next: () => {
        this.saving.set(false);
        this.saved.set(true);
      },
      error: (e: unknown) => {
        this.error.set(friendlyError(e));
        this.saving.set(false);
      },
    });
  }
}
