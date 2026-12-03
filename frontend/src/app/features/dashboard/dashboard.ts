import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Account, Transfer } from '../../core/api/models';
import { isProblem } from '../../core/api/problem';
import { AuthService } from '../../core/auth/auth.service';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

@Component({
  selector: 'app-dashboard',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, MoneyPipe, ErrorBanner],
  template: `
    <h1>Welcome, {{ auth.username() }}</h1>
    <app-error [error]="error()" />
    @if (auth.hasRole('customer')) {
      @if (blocked()) {
        <p class="banner error" role="alert">Your profile is blocked: you cannot send money or open accounts. Please contact support.</p>
      }
      @if (needsProfile()) {
        <p class="banner info">Complete your <a routerLink="/profile">profile</a> to receive notifications by email.</p>
      }
      <section>
        <h2>Your accounts</h2>
        @if (accounts().length === 0) {
          <p>No accounts yet. <a routerLink="/accounts">Open one</a>.</p>
        } @else {
          <ul class="cards">
            @for (a of accounts(); track a.id) {
              <li>
                <a [routerLink]="['/accounts', a.id]"><code>{{ a.id.slice(0, 8) }}…</code></a>
                <strong>{{ a.available | money }}</strong> available
                @if (a.reserved.amount !== '0.00') {
                  <small>({{ a.reserved | money }} on hold)</small>
                }
              </li>
            }
          </ul>
        }
      </section>
      <section>
        <h2>Latest transfers</h2>
        @if (transfers().length === 0) {
          <p>Nothing yet. <a routerLink="/transfers/new">Send money</a>.</p>
        } @else {
          <ul class="cards">
            @for (t of transfers(); track t.id) {
              <li><a [routerLink]="['/transfers', t.id]">{{ t.amount | money }}</a> <span class="pill" [class]="'pill ' + t.status.toLowerCase()">{{ t.status }}</span></li>
            }
          </ul>
          <a routerLink="/transfers">All transfers</a>
        }
      </section>
    } @else {
      <p>You are signed in as an operator. Use <a routerLink="/admin/customers">Customers</a> and <a routerLink="/admin/accounts">Accounts</a>.</p>
    }
  `,
})
export class Dashboard {
  protected readonly auth = inject(AuthService);
  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly accounts = signal<Account[]>([]);
  protected readonly transfers = signal<Transfer[]>([]);
  protected readonly needsProfile = signal(false);
  protected readonly blocked = signal(false);
  protected readonly error = signal<unknown>(null);

  constructor() {
    if (this.auth.hasRole('customer')) {
      this.api.profile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (c) => this.blocked.set(c.status === 'BLOCKED'),
        error: (e) => (isProblem(e, 404) ? this.needsProfile.set(true) : this.error.set(e)),
      });
      this.api.accounts().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (p) => this.accounts.set(p.items),
        error: (e) => this.error.set(e),
      });
      this.api.transfers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: (p) => this.transfers.set(p.items.slice(0, 5)),
        error: (e) => this.error.set(e),
      });
    }
  }
}
