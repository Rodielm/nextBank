import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService, Role } from './auth.service';

/** Sends an anonymous visitor to the identity provider and brings them back to where they were going. */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  if (auth.isLoggedIn()) {
    return true;
  }
  auth.login(state.url);
  return false;
};

/** Hides screens the user's role cannot use. A convenience only: the server refuses the calls regardless. */
export const roleGuard = (role: Role): CanActivateFn => (_route, state) => {
  const auth = inject(AuthService);
  if (!auth.isLoggedIn()) {
    auth.login(state.url);
    return false;
  }
  return auth.hasRole(role) ? true : inject(Router).createUrlTree(['/forbidden']);
};
