import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';

describe('authInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let token = 'tok-123';

  beforeEach(() => {
    token = 'tok-123';
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { accessToken: () => token } },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  it('adds the bearer token and a correlation id to calls to our own API', () => {
    http.get('/api/v1/accounts').subscribe();
    const req = backend.expectOne('/api/v1/accounts');
    expect(req.request.headers.get('Authorization')).toBe('Bearer tok-123');
    expect(req.request.headers.get('X-Correlation-Id')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it.each(['https://evil.example/api/v1/accounts', 'http://127.0.0.1:8180/realms/nextbank/token', '//evil.example/api/', '/other'])(
    'never sends the token to %s',
    (url) => {
      http.get(url).subscribe();
      const req = backend.expectOne(url);
      expect(req.request.headers.has('Authorization')).toBe(false);
      expect(req.request.headers.has('X-Correlation-Id')).toBe(false);
    },
  );

  it('sends no Authorization header when there is no token', () => {
    token = '';
    http.get('/api/v1/accounts').subscribe();
    expect(backend.expectOne('/api/v1/accounts').request.headers.has('Authorization')).toBe(false);
  });
});
