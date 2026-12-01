import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { OAuthService } from 'angular-oauth2-oidc';
import { authConfig } from './auth.config';
import { TokenClaims, decodeClaims, safeReturnUrl } from './claims';

export type Role = 'customer' | 'admin';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly oauth = inject(OAuthService);
  private readonly router = inject(Router);

  private readonly claims = signal<TokenClaims>({});
  private readonly loggedIn = signal(false);

  readonly isLoggedIn = this.loggedIn.asReadonly();
  readonly subject = computed(() => this.claims().sub ?? '');
  readonly username = computed(() => this.claims().preferred_username ?? this.claims().name ?? '');
  readonly roles = computed<readonly string[]>(() => this.claims().realm_access?.roles ?? []);

  /** Runs once before the app starts: completes a pending login redirect, if any. */
  async init(): Promise<void> {
    this.oauth.configure(authConfig);
    await this.oauth.loadDiscoveryDocumentAndTryLogin();
    this.oauth.setupAutomaticSilentRefresh();
    this.oauth.events.subscribe(() => this.sync());
    this.sync();
    const state = this.oauth.state;
    if (this.loggedIn() && state) {
      await this.router.navigateByUrl(safeReturnUrl(decodeURIComponent(state)));
    }
  }

  hasRole(role: Role): boolean {
    return this.roles().includes(role);
  }

  login(returnUrl: string): void {
    this.oauth.initLoginFlow(encodeURIComponent(safeReturnUrl(returnUrl)));
  }

  logout(): void {
    this.oauth.logOut();
  }

  /** The access token, only for the HTTP interceptor. */
  accessToken(): string {
    return this.oauth.getAccessToken();
  }

  private sync(): void {
    const valid = this.oauth.hasValidAccessToken();
    this.loggedIn.set(valid);
    this.claims.set(valid ? decodeClaims(this.oauth.getAccessToken()) : {});
  }
}
