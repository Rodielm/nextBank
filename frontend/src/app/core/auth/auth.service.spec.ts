import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { OAuthService } from 'angular-oauth2-oidc';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from './auth.service';

function setup(state: string | null, loggedIn = true) {
  const oauth = {
    state,
    events: { subscribe: vi.fn() },
    configure: vi.fn(),
    loadDiscoveryDocumentAndTryLogin: vi.fn().mockResolvedValue(true),
    setupAutomaticSilentRefresh: vi.fn(),
    hasValidAccessToken: () => loggedIn,
    getAccessToken: () => '',
    initLoginFlow: vi.fn(),
  };
  TestBed.configureTestingModule({ providers: [{ provide: OAuthService, useValue: oauth }, { provide: Router, useValue: {} }] });
  return { oauth, auth: TestBed.inject(AuthService) };
}

describe('AuthService return URL', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('sends the destination to the identity provider as a plain path (the library encodes it)', () => {
    const { oauth, auth } = setup(null);
    auth.login('/profile?tab=1');
    expect(oauth.initLoginFlow).toHaveBeenCalledWith('/profile?tab=1');
  });

  it('refuses to send an off-site destination at all', () => {
    const { oauth, auth } = setup(null);
    auth.login('https://evil.example/');
    expect(oauth.initLoginFlow).toHaveBeenCalledWith('/');
  });

  it('resumes the destination the library hands back (encoded once), exactly once', async () => {
    const { auth } = setup('%2Fprofile');
    await auth.init();
    expect(auth.consumeReturnUrl()).toBe('/profile');
    expect(auth.consumeReturnUrl()).toBeNull();
  });

  it('never resumes an off-site destination smuggled into the state', async () => {
    const { auth } = setup(encodeURIComponent('https://evil.example/'));
    await auth.init();
    expect(auth.consumeReturnUrl()).toBe('/');
  });

  it('has nothing to resume when no login was in progress', async () => {
    const { auth } = setup(null);
    await auth.init();
    expect(auth.consumeReturnUrl()).toBeNull();
  });

  it('starts anonymously and explains when the identity provider cannot be reached', async () => {
    const { oauth, auth } = setup(null, false);
    oauth.loadDiscoveryDocumentAndTryLogin.mockRejectedValue(new Error('network'));
    await auth.init();
    expect(auth.isLoggedIn()).toBe(false);
    expect(auth.initError()).toMatch(/could not reach the sign-in service/i);
  });
});
