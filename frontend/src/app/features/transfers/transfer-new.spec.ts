import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { TransferNew } from './transfer-new';

const FROM = '11111111-1111-4111-8111-111111111111';
const TO = '22222222-2222-4222-8222-222222222222';
const account = { id: FROM, customerId: 'c', currency: 'EUR', status: 'OPEN', balance: { amount: '100.00', currency: 'EUR' },
  reserved: { amount: '0.00', currency: 'EUR' }, available: { amount: '100.00', currency: 'EUR' }, openedAt: '2026-01-01T00:00:00Z' };

describe('TransferNew', () => {
  let backend: HttpTestingController;
  let component: TransferNew;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    backend = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(TransferNew);
    component = fixture.componentInstance;
    backend.expectOne((r) => r.url === '/api/v1/accounts').flush({ items: [account] });
  });

  const form = () => (component as unknown as { form: TransferNew['form'] }).form;
  const submit = () => (component as unknown as { submit(): void }).submit();
  const fill = (amount: string) => form().setValue({ from: FROM, to: TO, amount });

  it('preselects the only account', () => {
    expect(form().controls.from.value).toBe(FROM);
  });

  it.each(['0', '0.00', '00.0', '-1', '1.234', '1e3', 'abc', '', '1,5', ' 5'])('rejects the amount "%s"', (amount) => {
    fill(amount);
    expect(form().controls.amount.valid).toBe(false);
  });

  it.each(['0.01', '1', '25.5', '25.50', '1000.00', '9999999999999.99'])('accepts the amount "%s"', (amount) => {
    fill(amount);
    expect(form().controls.amount.valid).toBe(true);
  });

  it('refuses a destination that is not an account id', () => {
    form().setValue({ from: FROM, to: 'not-a-uuid', amount: '5.00' });
    expect(form().controls.to.valid).toBe(false);
    submit();
    backend.expectNone('/api/v1/transfers');
  });

  it('sends the amount exactly as typed, as a string, with an idempotency key', () => {
    fill('25.50');
    submit();
    const req = backend.expectOne('/api/v1/transfers');
    expect(req.request.body).toEqual({ fromAccountId: FROM, toAccountId: TO, amount: { amount: '25.50', currency: 'EUR' } });
    expect(typeof req.request.body.amount.amount).toBe('string');
    expect(req.request.headers.get('Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
  });

  it('reuses the same key when the same form is sent again after a failure, so a retry cannot pay twice', () => {
    fill('25.50');
    submit();
    const first = backend.expectOne('/api/v1/transfers');
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({}, { status: 503, statusText: 'Unavailable' });

    submit();
    const second = backend.expectOne('/api/v1/transfers');
    expect(second.request.headers.get('Idempotency-Key')).toBe(key);
  });

  it('uses a new key as soon as the user changes anything', () => {
    fill('25.50');
    submit();
    const first = backend.expectOne('/api/v1/transfers');
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({}, { status: 503, statusText: 'Unavailable' });

    form().controls.amount.setValue('26.00');
    submit();
    expect(backend.expectOne('/api/v1/transfers').request.headers.get('Idempotency-Key')).not.toBe(key);
  });

  it('ignores a second click while the first request is in flight', () => {
    fill('25.50');
    submit();
    submit();
    backend.expectOne('/api/v1/transfers');
  });

  it('goes to the status page of the new transfer', () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fill('25.50');
    submit();
    backend.expectOne('/api/v1/transfers').flush({ id: 'tr-1', status: 'PENDING' }, { status: 202, statusText: 'Accepted' });
    expect(navigate).toHaveBeenCalledWith(['/transfers', 'tr-1']);
  });
});
