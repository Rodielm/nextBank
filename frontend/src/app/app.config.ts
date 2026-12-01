import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, inject, provideAppInitializer, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { MemoryStorage, OAuthStorage, provideOAuthClient } from 'angular-oauth2-oidc';
import { routes } from './app.routes';
import { authInterceptor } from './core/auth/auth.interceptor';
import { AuthService } from './core/auth/auth.service';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes, withComponentInputBinding()),
    provideHttpClient(withInterceptors([authInterceptor])),
    provideOAuthClient(),
    // Tokens live in JS memory only: nothing for an XSS payload to read from localStorage/sessionStorage later. The
    // cost is a redirect to the identity provider after a reload, which its own session cookie makes near-instant.
    { provide: OAuthStorage, useFactory: () => new MemoryStorage() },
    provideAppInitializer(() => inject(AuthService).init()),
  ],
};
