import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Account } from '../../core/api/models';
import { AuthService } from '../../core/auth/auth.service';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

@Component({
  selector: 'app-accounts',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, MoneyPipe, ErrorBanner],
  template: `
    <h1>Accounts</h1>
    <app-error [error]="error()" />
    @if (accounts().length === 0 && !loading()) {
      <p>You have no accounts yet.</p>
    } @else {
      <table>
        <thead><tr><th>Account</th><th>Status</th><th class="num">Balance</th><th class="num">On hold</th><th class="num">Available</th></tr></thead>
        <tbody>
          @for (a of accounts(); track a.id) {
            <tr>
              <td><a [routerLink]="['/accounts', a.id]"><code>{{ a.id }}</code></a></td>
              <td>{{ a.status }}</td>
              <td class="num">{{ a.balance | money }}</td>
              <td class="num">{{ a.reserved | money }}</td>
              <td class="num"><strong>{{ a.available | money }}</strong></td>
            </tr>
          }
        </tbody>
      </table>
    }
    @if (more()) {
      <button type="button" (click)="load(more())">Load more</button>
    }
    <p><button type="button" (click)="open()" [disabled]="opening()">Open a new EUR account</button></p>
    <p class="hint">Money in an account is simulated. An operator adds funds.</p>
  `,
})
export class Accounts {
  private readonly api = inject(Api);
  private readonly auth = inject(AuthService);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly accounts = signal<Account[]>([]);
  protected readonly more = signal<string | undefined>(undefined);
  protected readonly loading = signal(true);
  protected readonly opening = signal(false);
  protected readonly error = signal<unknown>(null);

  constructor() {
    this.load();
  }

  protected load(after?: string): void {
    this.api.accounts(after).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.accounts.update((current) => [...current, ...page.items]);
        this.more.set(page.next);
        this.loading.set(false);
      },
      error: (e) => {
        this.error.set(e);
        this.loading.set(false);
      },
    });
  }

  protected open(): void {
    this.opening.set(true);
    this.error.set(null);
    this.api.openAccount(this.auth.subject()).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (a) => {
        this.accounts.update((current) => [...current, a]);
        this.opening.set(false);
      },
      error: (e) => {
        this.error.set(e);
        this.opening.set(false);
      },
    });
  }
}
