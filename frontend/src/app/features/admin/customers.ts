import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api/api';
import { Customer } from '../../core/api/models';
import { ErrorBanner } from '../../shared/error-banner';

@Component({
  selector: 'app-admin-customers',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, RouterLink, ErrorBanner],
  template: `
    <h1>Customers</h1>
    <app-error [error]="error()" />
    <table>
      <thead><tr><th>Name</th><th>Email</th><th>Status</th><th>Registered</th><th></th></tr></thead>
      <tbody>
        @for (c of customers(); track c.id) {
          <tr>
            <td>{{ c.fullName }}</td>
            <td>{{ c.email }}</td>
            <td><span class="pill" [class]="'pill ' + (c.status === 'ACTIVE' ? 'completed' : 'failed')">{{ c.status }}</span></td>
            <td>{{ c.createdAt | date: 'mediumDate' }}</td>
            <td>
              <a [routerLink]="['/admin/accounts']" [queryParams]="{ customerId: c.id }">Accounts</a>
              <button type="button" (click)="toggle(c)" [disabled]="busy() === c.id">{{ c.status === 'ACTIVE' ? 'Block' : 'Unblock' }}</button>
            </td>
          </tr>
        } @empty {
          <tr><td colspan="5">No customers have registered yet.</td></tr>
        }
      </tbody>
    </table>
    @if (more()) {
      <button type="button" (click)="load(more())">Load more</button>
    }
  `,
})
export class AdminCustomers {
  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly customers = signal<Customer[]>([]);
  protected readonly more = signal<string | undefined>(undefined);
  protected readonly busy = signal('');
  protected readonly error = signal<unknown>(null);

  constructor() {
    this.load();
  }

  protected load(after?: string): void {
    this.api.customers(after).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (page) => {
        this.customers.update((current) => [...current, ...page.items]);
        this.more.set(page.next);
      },
      error: (e) => this.error.set(e),
    });
  }

  protected toggle(c: Customer): void {
    this.busy.set(c.id);
    this.error.set(null);
    this.api.setCustomerBlocked(c.id, c.status === 'ACTIVE').pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (updated) => {
        this.customers.update((list) => list.map((x) => (x.id === updated.id ? updated : x)));
        this.busy.set('');
      },
      error: (e) => {
        this.error.set(e);
        this.busy.set('');
      },
    });
  }
}
