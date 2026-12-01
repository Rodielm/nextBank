import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, EMPTY, switchMap, takeWhile, timer } from 'rxjs';
import { Api } from '../../core/api/api';
import { Transfer } from '../../core/api/models';
import { failureText } from '../../core/api/problem';
import { ErrorBanner } from '../../shared/error-banner';
import { MoneyPipe } from '../../shared/money.pipe';

const STAGES: Record<string, string> = {
  RESERVE: 'Setting the money aside',
  ASSESS: 'Waiting for the security check',
  SETTLE: 'Moving the money',
  RELEASE: 'Giving the money back',
};

/** Follows a transfer until it is final. A transfer is asynchronous by design: it may stay PENDING for a while. */
@Component({
  selector: 'app-transfer-detail',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MoneyPipe, DatePipe, ErrorBanner, RouterLink],
  template: `
    <h1>Transfer</h1>
    <app-error [error]="error()" />
    @if (transfer(); as t) {
      <p class="status" [class]="'status ' + t.status.toLowerCase()" role="status" aria-live="polite">
        @switch (t.status) {
          @case ('PENDING') { <strong>In progress</strong>@if (t.stage) { — {{ stage(t.stage) }} } }
          @case ('COMPLETED') { <strong>Completed</strong> — the money moved. }
          @case ('FAILED') { <strong>Failed.</strong> {{ failure(t.failureCode) }} }
        }
      </p>
      <dl class="summary">
        <div><dt>Amount</dt><dd>{{ t.amount | money }}</dd></div>
        <div><dt>From</dt><dd><code>{{ t.fromAccountId }}</code></dd></div>
        <div><dt>To</dt><dd><code>{{ t.toAccountId }}</code></dd></div>
        <div><dt>Requested</dt><dd>{{ t.createdAt | date: 'medium' }}</dd></div>
        <div><dt>Reference</dt><dd><code>{{ t.id }}</code></dd></div>
      </dl>
    }
    <p><a routerLink="/transfers">All transfers</a> · <a routerLink="/transfers/new">New transfer</a></p>
  `,
})
export class TransferDetail {
  readonly id = input.required<string>();

  private readonly api = inject(Api);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly transfer = signal<Transfer | null>(null);
  protected readonly error = signal<unknown>(null);

  constructor() {
    queueMicrotask(() =>
      timer(0, 1000).pipe(
        switchMap(() => this.api.transfer(this.id()).pipe(catchError((e) => { this.error.set(e); return EMPTY; }))),
        takeWhile((t) => t.status === 'PENDING', true),
        takeUntilDestroyed(this.destroyRef),
      ).subscribe((t) => this.transfer.set(t)));
  }

  protected stage(s: string): string {
    return STAGES[s] ?? s;
  }

  protected failure(code: string | undefined): string {
    return failureText(code);
  }
}
