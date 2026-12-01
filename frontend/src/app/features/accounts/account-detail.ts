import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Account, Entry } from '../../core/api/models';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

@Component({
  selector: 'app-account-detail',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MoneyPipe, DatePipe, ErrorBanner, RouterLink],
  template: `
    <h1>Account</h1>
    <app-error [error]="error()" />
    @if (account(); as a) {
      <p><code>{{ a.id }}</code> · {{ a.status }}</p>
      <dl class="summary">
        <div><dt>Balance</dt><dd>{{ a.balance | money }}</dd></div>
        <div><dt>On hold</dt><dd>{{ a.reserved | money }}</dd></div>
        <div><dt>Available</dt><dd><strong>{{ a.available | money }}</strong></dd></div>
      </dl>
      <h2>Movements</h2>
      @if (entries().length === 0 && !loading()) {
        <p>No movements yet.</p>
      } @else {
        <table>
          <thead><tr><th>When</th><th>Type</th><th class="num">Amount</th></tr></thead>
          <tbody>
            @for (e of entries(); track e.entryId) {
              <tr>
                <td>{{ e.createdAt | date: 'medium' }}</td>
                <td>{{ e.type }}</td>
                <td class="num" [class.credit]="e.direction === 'CREDIT'" [class.debit]="e.direction === 'DEBIT'">{{ e.amount | money }}</td>
              </tr>
            }
          </tbody>
        </table>
      }
      @if (more()) {
        <button type="button" (click)="loadEntries(more())">Load more</button>
      }
    }
    <p><a routerLink="/accounts">Back to accounts</a></p>
  `,
})
export class AccountDetail {
  readonly id = input.required<string>();

  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly account = signal<Account | null>(null);
  protected readonly entries = signal<Entry[]>([]);
  protected readonly more = signal<string | undefined>(undefined);
  protected readonly loading = signal(true);
  protected readonly error = signal<unknown>(null);

  constructor() {
    queueMicrotask(() => {
      this.api.account(this.id()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (a) => this.account.set(a),
        error: (e) => this.error.set(e),
      });
      this.loadEntries();
    });
  }

  protected loadEntries(cursor?: string): void {
    this.api.entries(this.id(), cursor).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.entries.update((current) => [...current, ...page.items]);
        this.more.set(page.nextCursor);
        this.loading.set(false);
      },
      error: (e) => {
        this.error.set(e);
        this.loading.set(false);
      },
    });
  }
}
