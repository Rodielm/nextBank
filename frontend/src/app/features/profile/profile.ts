import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Api } from '../../core/api/api';
import { isProblem } from '../../core/api/problem';
import { ErrorBanner } from '../../shared/error-banner';

@Component({
  selector: 'app-profile',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ErrorBanner],
  template: `
    <h1>Profile</h1>
    @if (isNew()) {
      <p class="banner info">You have not registered a profile yet. Register one to receive notifications by email.</p>
    }
    <app-error [error]="error()" />
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <label>Full name
        <input formControlName="fullName" autocomplete="name" maxlength="120" />
      </label>
      <label>Email
        <input formControlName="email" type="email" autocomplete="email" maxlength="254" />
      </label>
      @if (status()) {
        <p>Status: <strong>{{ status() }}</strong></p>
      }
      <button type="submit" [disabled]="form.invalid || saving()">{{ isNew() ? 'Register' : 'Save' }}</button>
      @if (saved()) {
        <span class="ok" role="status"> Saved.</span>
      }
    </form>
  `,
})
export class Profile {
  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly form = inject(FormBuilder).nonNullable.group({
    fullName: ['', [Validators.required, Validators.maxLength(120)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(254)]],
  });
  protected readonly isNew = signal(false);
  protected readonly status = signal('');
  protected readonly saving = signal(false);
  protected readonly saved = signal(false);
  protected readonly error = signal<unknown>(null);

  constructor() {
    this.api.profile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (c) => {
        this.form.setValue({ fullName: c.fullName, email: c.email });
        this.status.set(c.status);
      },
      error: (e) => (isProblem(e, 404) ? this.isNew.set(true) : this.error.set(e)),
    });
  }

  protected save(): void {
    if (this.form.invalid) {
      return;
    }
    this.saving.set(true);
    this.saved.set(false);
    this.error.set(null);
    const { fullName, email } = this.form.getRawValue();
    this.api.saveProfile(fullName, email).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (c) => {
        this.status.set(c.status);
        this.isNew.set(false);
        this.saved.set(true);
        this.saving.set(false);
      },
      error: (e) => {
        this.error.set(e);
        this.saving.set(false);
      },
    });
  }
}
