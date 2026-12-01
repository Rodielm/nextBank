import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Transfer } from '../../core/api/models';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

@Component({
  selector: 'app-transfer-list',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, DatePipe, MoneyPipe, ErrorBanner],
  template: `
    <h1>Transfers</h1>
    <app-error [error]="error()" />
    @if (transfers().length === 0 && !loading()) {
      <p>No transfers yet.</p>
    } @else {
      <table>
        <thead><tr><th>When</th><th>To</th><th class="num">Amount</th><th>Status</th></tr></thead>
        <tbody>
          @for (t of transfers(); track t.id) {
            <tr>
              <td><a [routerLink]="['/transfers', t.id]">{{ t.createdAt | date: 'medium' }}</a></td>
              <td><code>{{ t.toAccountId }}</code></td>
              <td class="num">{{ t.amount | money }}</td>
              <td><span class="pill" [class]="'pill ' + t.status.toLowerCase()">{{ t.status }}</span></td>
            </tr>
          }
        </tbody>
      </table>
    }
    @if (more()) {
      <button type="button" (click)="load(more())">Load more</button>
    }
  `,
})
export class TransferList {
  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly transfers = signal<Transfer[]>([]);
  protected readonly more = signal<string | undefined>(undefined);
  protected readonly loading = signal(true);
  protected readonly error = signal<unknown>(null);

  constructor() {
    this.load();
  }

  protected load(cursor?: string): void {
    this.api.transfers(cursor).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.transfers.update((current) => [...current, ...page.items]);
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
