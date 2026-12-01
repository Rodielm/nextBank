/** What the UI reads from the access token to decide WHAT TO SHOW. It is never a security decision: every API
 *  call is authorised again by the server, and a token edited in the browser would simply be refused there. */
export interface TokenClaims {
  sub?: string;
  preferred_username?: string;
  name?: string;
  realm_access?: { roles?: string[] };
}

export function decodeClaims(token: string | null | undefined): TokenClaims {
  if (!token) {
    return {};
  }
  try {
    const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const json = decodeURIComponent(
      atob(payload).split('').map((c) => '%' + c.charCodeAt(0).toString(16).padStart(2, '0')).join(''),
    );
    return JSON.parse(json) as TokenClaims;
  } catch {
    return {};
  }
}

/** Only a path inside this app may be a post-login destination: anything else would be an open redirect. */
export function safeReturnUrl(candidate: string | null | undefined): string {
  if (candidate && candidate.startsWith('/') && !candidate.startsWith('//') && !candidate.includes('\\')) {
    return candidate;
  }
  return '/';
}
