import { describe, expect, it } from 'vitest';
import { decodeClaims, safeReturnUrl } from './claims';

function jwt(payload: object): string {
  const b64 = (o: object) => btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(o)))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${b64({ alg: 'none' })}.${b64(payload)}.sig`;
}

describe('decodeClaims', () => {
  it('reads the subject, name and realm roles', () => {
    const claims = decodeClaims(jwt({ sub: 'abc', preferred_username: 'alice', realm_access: { roles: ['customer'] } }));
    expect(claims.sub).toBe('abc');
    expect(claims.preferred_username).toBe('alice');
    expect(claims.realm_access?.roles).toEqual(['customer']);
  });

  it('handles non-ASCII names', () => {
    expect(decodeClaims(jwt({ name: 'José Ñandú' })).name).toBe('José Ñandú');
  });

  it.each([null, undefined, '', 'not-a-token', 'a.b.c', 'a..c'])('returns no claims for %s instead of throwing', (token) => {
    expect(decodeClaims(token)).toEqual({});
  });
});

describe('safeReturnUrl (open redirect defence)', () => {
  it.each(['/', '/accounts', '/transfers/123?x=1'])('keeps the in-app path %s', (url) => {
    expect(safeReturnUrl(url)).toBe(url);
  });

  it.each(['https://evil.example/', '//evil.example', '/\\evil.example', 'javascript:alert(1)', 'accounts', '', null, undefined])(
    'refuses %s and falls back to the home page',
    (url) => {
      expect(safeReturnUrl(url as string | null | undefined)).toBe('/');
    },
  );
});
