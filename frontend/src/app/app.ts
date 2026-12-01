import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, first } from 'rxjs';
import { AuthService } from './core/auth/auth.service';

@Component({
  selector: 'app-root',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header class="top">
      <a routerLink="/" class="brand">nextBank <small>educational · simulated money</small></a>
      @if (auth.isLoggedIn()) {
        <nav aria-label="Main">
          <a routerLink="/" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">Home</a>
          @if (auth.hasRole('customer')) {
            <a routerLink="/accounts" routerLinkActive="active">Accounts</a>
            <a routerLink="/transfers/new" routerLinkActive="active">New transfer</a>
          }
          <a routerLink="/transfers" routerLinkActive="active" [routerLinkActiveOptions]="{ exact: true }">Transfers</a>
          @if (auth.hasRole('customer')) {
            <a routerLink="/profile" routerLinkActive="active">Profile</a>
          }
          @if (auth.hasRole('admin')) {
            <a routerLink="/admin/customers" routerLinkActive="active">Customers</a>
            <a routerLink="/admin/accounts" routerLinkActive="active">Accounts (operator)</a>
          }
        </nav>
        <span class="who">{{ auth.username() }}</span>
        <button type="button" class="link" (click)="auth.logout()">Sign out</button>
      } @else {
        <button type="button" (click)="auth.login('/')">Sign in</button>
      }
    </header>
    @if (auth.initError()) {
      <p class="banner error" role="alert">{{ auth.initError() }}</p>
    }
    <main><router-outlet /></main>
  `,
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  constructor() {
    // Resume where the user was going before the sign-in redirect, after the router's first navigation.
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), first(), takeUntilDestroyed()).subscribe(() => {
      const url = this.auth.consumeReturnUrl();
      if (url) {
        void this.router.navigateByUrl(url, { replaceUrl: true });
      }
    });
  }
}
