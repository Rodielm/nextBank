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
  private readonly failure = signal('');
  private pendingReturnUrl: string | null = null;

  readonly isLoggedIn = this.loggedIn.asReadonly();
  /** Set when the identity provider could not be reached or the login could not be completed. */
  readonly initError = this.failure.asReadonly();
  readonly subject = computed(() => this.claims().sub ?? '');
  readonly username = computed(() => this.claims().preferred_username ?? this.claims().name ?? '');
  readonly roles = computed<readonly string[]>(() => this.claims().realm_access?.roles ?? []);

  /** Runs once before the app starts: completes a pending login redirect, if any. */
  async init(): Promise<void> {
    try {
      this.oauth.configure(authConfig);
      await this.oauth.loadDiscoveryDocumentAndTryLogin();
      this.oauth.setupAutomaticSilentRefresh();
      this.oauth.events.subscribe(() => this.sync());
      this.sync();
      const state = this.oauth.state;
      if (this.loggedIn() && state) {
        // NOT navigated here: the router's own first navigation (to the redirect URI) has not happened yet and would
        // overwrite this one. The shell takes it with consumeReturnUrl() once that navigation has finished.
        this.pendingReturnUrl = safeReturnUrl(decodeURIComponent(state));
      }
    } catch {
      // never leave a blank page: say what is wrong. The app still starts, anonymous.
      this.failure.set('We could not reach the sign-in service. Check your connection and reload the page.');
    }
  }

  /** Where the user was heading before the sign-in redirect, once; null if there is nothing to resume. */
  consumeReturnUrl(): string | null {
    const url = this.pendingReturnUrl;
    this.pendingReturnUrl = null;
    return url;
  }

  hasRole(role: Role): boolean {
    return this.roles().includes(role);
  }

  login(returnUrl: string): void {
    // The library URL-encodes the state itself; `oauth.state` comes back encoded ONCE, which init() decodes ONCE.
    this.oauth.initLoginFlow(safeReturnUrl(returnUrl));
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
