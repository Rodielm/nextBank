import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Account } from '../../core/api/models';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

const UUID = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
const AMOUNT = /^(?!0+(\.0{1,2})?$)\d{1,13}(\.\d{1,2})?$/;

/** Operator view of one customer's accounts: freeze, close and add simulated money. */
@Component({
  selector: 'app-admin-accounts',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MoneyPipe, ErrorBanner, RouterLink],
  template: `
    <h1>Customer accounts</h1>
    <app-error [error]="error()" />
    <form [formGroup]="lookup" (ngSubmit)="search()" novalidate>
      <label>Customer id
        <input formControlName="customerId" autocomplete="off" spellcheck="false" />
      </label>
      <button type="submit" [disabled]="lookup.invalid">Show accounts</button>
      <a routerLink="/admin/customers">Customer list</a>
    </form>
    @if (searched()) {
      <table>
        <thead><tr><th>Account</th><th>Status</th><th class="num">Balance</th><th class="num">On hold</th><th></th></tr></thead>
        <tbody>
          @for (a of accounts(); track a.id) {
            <tr>
              <td><a [routerLink]="['/accounts', a.id]"><code>{{ a.id }}</code></a></td>
              <td>{{ a.status }}</td>
              <td class="num">{{ a.balance | money }}</td>
              <td class="num">{{ a.reserved | money }}</td>
              <td class="actions">
                @if (a.status === 'OPEN') { <button type="button" (click)="change(a, 'freeze')">Freeze</button> }
                @if (a.status === 'FROZEN') { <button type="button" (click)="change(a, 'unfreeze')">Unfreeze</button> }
                @if (a.status !== 'CLOSED') { <button type="button" (click)="change(a, 'close')">Close</button> }
                @if (a.status === 'OPEN') { <button type="button" (click)="choose(a)">Add money</button> }
              </td>
            </tr>
          } @empty {
            <tr><td colspan="5">This customer has no accounts.</td></tr>
          }
        </tbody>
      </table>
    }
    @if (funding(); as target) {
      <form [formGroup]="fundForm" (ngSubmit)="fund(target)" novalidate>
        <h2>Add simulated money to <code>{{ target.id.slice(0, 8) }}…</code></h2>
        <label>Amount (EUR)
          <input formControlName="amount" inputmode="decimal" autocomplete="off" placeholder="100.00" />
        </label>
        <button type="submit" [disabled]="fundForm.invalid">Add money</button>
        <button type="button" class="link" (click)="funding.set(null)">Cancel</button>
      </form>
    }
  `,
})
export class AdminAccounts {
  readonly customerId = input<string>();

  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly lookup = inject(FormBuilder).nonNullable.group({
    customerId: ['', [Validators.required, Validators.pattern(UUID)]],
  });
  protected readonly fundForm = inject(FormBuilder).nonNullable.group({
    amount: ['', [Validators.required, Validators.pattern(AMOUNT)]],
  });
  protected readonly accounts = signal<Account[]>([]);
  protected readonly searched = signal(false);
  protected readonly funding = signal<Account | null>(null);
  protected readonly error = signal<unknown>(null);

  /** One key per intention, so a double click on "Add money" cannot create money twice. */
  private fundingKey = crypto.randomUUID();

  constructor() {
    queueMicrotask(() => {
      const preset = this.customerId();
      if (preset) {
        this.lookup.setValue({ customerId: preset });
        this.search();
      }
    });
    this.fundForm.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => (this.fundingKey = crypto.randomUUID()));
  }

  protected search(): void {
    this.error.set(null);
    this.api.accountsOf(this.lookup.controls.customerId.value.toLowerCase()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.accounts.set(page.items);
        this.searched.set(true);
      },
      error: (e) => this.error.set(e),
    });
  }

  protected change(account: Account, action: 'freeze' | 'unfreeze' | 'close'): void {
    this.error.set(null);
    this.api.setAccountState(account.id, action).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => this.search(),
      error: (e) => this.error.set(e),
    });
  }

  protected choose(account: Account): void {
    this.fundForm.reset();
    this.fundingKey = crypto.randomUUID();
    this.funding.set(account);
  }

  protected fund(account: Account): void {
    if (this.fundForm.invalid) {
      return;
    }
    this.error.set(null);
    this.api.fund(account.id, { amount: this.fundForm.controls.amount.value, currency: 'EUR' }, this.fundingKey)
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.funding.set(null);
          this.search();
        },
        error: (e) => this.error.set(e),
      });
  }
}
