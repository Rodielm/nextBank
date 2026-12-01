import { OAuthStorage } from 'angular-oauth2-oidc';

/** The values the library needs ACROSS the redirect to the identity provider and back (the page reloads in between). */
const SURVIVES_REDIRECT = new Set(['PKCE_verifier', 'nonce']);

/**
 * Where the OAuth library keeps its state. Tokens (access, id and refresh) live ONLY in this object's memory, so a
 * script injected into the page cannot find them in localStorage/sessionStorage later. The two short-lived values of
 * a login in progress (the PKCE verifier and the nonce) must survive the redirect, so they go to sessionStorage and
 * are useless without the one-time authorization code that only the identity provider's redirect carries.
 *
 * Cost of this choice: reloading the page costs one redirect to Keycloak, which its own session cookie makes
 * near-instant. A refresh token in memory is also lost on reload; that is the point.
 */
export class FlowStorage implements OAuthStorage {
  private readonly memory = new Map<string, string>();

  constructor(private readonly session: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> = sessionStorage) {}

  getItem(key: string): string | null {
    return SURVIVES_REDIRECT.has(key) ? this.session.getItem(key) : (this.memory.get(key) ?? null);
  }

  setItem(key: string, data: string): void {
    if (SURVIVES_REDIRECT.has(key)) {
      this.session.setItem(key, data);
    } else {
      this.memory.set(key, data);
    }
  }

  removeItem(key: string): void {
    if (SURVIVES_REDIRECT.has(key)) {
      this.session.removeItem(key);
    } else {
      this.memory.delete(key);
    }
  }
}
