import { beforeEach, describe, expect, it } from 'vitest';
import { FlowStorage } from './flow-storage';

function fakeSession() {
  const data = new Map<string, string>();
  return {
    data,
    getItem: (k: string) => data.get(k) ?? null,
    setItem: (k: string, v: string) => void data.set(k, v),
    removeItem: (k: string) => void data.delete(k),
  };
}

describe('FlowStorage', () => {
  let session: ReturnType<typeof fakeSession>;
  beforeEach(() => (session = fakeSession()));

  it.each(['PKCE_verifier', 'nonce'])('keeps %s across a page reload, which the redirect to the identity provider causes', (key) => {
    new FlowStorage(session).setItem(key, 'v1');
    expect(new FlowStorage(session).getItem(key)).toBe('v1'); // a NEW instance = the reloaded page
  });

  it.each(['access_token', 'id_token', 'refresh_token', 'expires_at', 'id_token_claims_obj'])(
    'keeps %s only in memory: never in sessionStorage, gone after a reload',
    (key) => {
      const storage = new FlowStorage(session);
      storage.setItem(key, 'secret');
      expect(storage.getItem(key)).toBe('secret');
      expect(session.data.size).toBe(0);
      expect(new FlowStorage(session).getItem(key)).toBeNull();
    },
  );

  it('removes from the right place', () => {
    const storage = new FlowStorage(session);
    storage.setItem('PKCE_verifier', 'x');
    storage.setItem('access_token', 'y');
    storage.removeItem('PKCE_verifier');
    storage.removeItem('access_token');
    expect(storage.getItem('PKCE_verifier')).toBeNull();
    expect(storage.getItem('access_token')).toBeNull();
    expect(session.data.size).toBe(0);
  });

  it('answers null for an unknown key', () => {
    expect(new FlowStorage(session).getItem('nothing')).toBeNull();
  });
});
