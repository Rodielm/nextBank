import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { Api } from '../../core/api/api';
import { Account } from '../../core/api/models';
import { ErrorBanner } from '../../shared/error-banner';

const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
/** A positive amount with at most two decimals, written as the user typed it (never converted to a number). */
const AMOUNT = /^(?!0+(\.0{1,2})?$)\d{1,13}(\.\d{1,2})?$/;

@Component({
  selector: 'app-transfer-new',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ErrorBanner],
  template: `
    <h1>New transfer</h1>
    <app-error [error]="error()" />
    <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
      <label>From
        <select formControlName="from">
          <option value="" disabled>Choose an account</option>
          @for (a of accounts(); track a.id) {
            <option [value]="a.id">{{ a.id }} — available {{ a.available.amount }} {{ a.available.currency }}</option>
          }
        </select>
      </label>
      <label>To (account id)
        <input formControlName="to" autocomplete="off" spellcheck="false" placeholder="00000000-0000-0000-0000-000000000000" />
      </label>
      <label>Amount (EUR)
        <input formControlName="amount" inputmode="decimal" autocomplete="off" placeholder="25.00" />
      </label>
      @if (form.controls.amount.touched && form.controls.amount.invalid) {
        <p class="field-error">Enter a positive amount with at most two decimals, for example 25.00.</p>
      }
      @if (form.controls.to.touched && form.controls.to.invalid) {
        <p class="field-error">The destination must be an account id.</p>
      }
      <p class="hint">Transfers of 1000.00 EUR or more are also checked by our security service and may take a little longer.</p>
      <button type="submit" [disabled]="form.invalid || sending()">Send</button>
    </form>
  `,
})
export class TransferNew {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly accounts = signal<Account[]>([]);
  protected readonly sending = signal(false);
  protected readonly error = signal<unknown>(null);

  protected readonly form = inject(FormBuilder).nonNullable.group({
    from: ['', Validators.required],
    to: ['', [Validators.required, Validators.pattern(UUID)]],
    amount: ['', [Validators.required, Validators.pattern(AMOUNT)]],
  });

  /**
   * One key per INTENTION. It is kept across retries of the same form (a lost response or a double click then returns
   * the same transfer instead of creating a second one) and renewed as soon as the user changes anything.
   */
  private idempotencyKey = crypto.randomUUID();

  constructor() {
    this.api.accounts().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.accounts.set(page.items);
        if (page.items.length === 1) {
          this.form.controls.from.setValue(page.items[0].id);
        }
      },
      error: (e) => this.error.set(e),
    });
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => (this.idempotencyKey = crypto.randomUUID()));
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.sending()) {
      return;
    }
    const { from, to, amount } = this.form.getRawValue();
    this.sending.set(true);
    this.error.set(null);
    this.api.createTransfer(from, to.toLowerCase(), { amount, currency: 'EUR' }, this.idempotencyKey)
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (t) => this.router.navigate(['/transfers', t.id]),
        error: (e) => {
          this.error.set(e);
          this.sending.set(false);
        },
      });
  }
}
