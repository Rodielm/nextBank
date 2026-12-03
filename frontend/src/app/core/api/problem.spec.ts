import { HttpErrorResponse } from '@angular/common/http';
import { describe, expect, it } from 'vitest';
import { describeError, failureText } from './problem';

const http = (status: number, body?: object) => new HttpErrorResponse({ status, error: body });

describe('describeError', () => {
  it('says the server is unreachable when there was no response', () => {
    expect(describeError(http(0)).message).toMatch(/cannot reach the server/i);
  });

  it('uses a friendly text for known problem types and keeps the correlation id', () => {
    const r = describeError(http(422, { type: 'urn:nextbank:problem:insufficient-funds', correlationId: 'c-1' }));
    expect(r.message).toMatch(/not enough available money/i);
    expect(r.correlationId).toBe('c-1');
  });

  it('lists field errors of a validation problem', () => {
    const r = describeError(http(400, { type: 'urn:nextbank:problem:invalid-request', errors: [{ field: 'email', message: 'must be valid' }] }));
    expect(r.message).toContain('email: must be valid');
  });

  it('does not leak server internals on a 500', () => {
    const r = describeError(http(500, { type: 'urn:nextbank:problem:internal-error', detail: 'NullPointerException at Foo.java:12' }));
    expect(r.message).not.toContain('NullPointer');
  });

  it('asks to sign in again on a 401', () => {
    expect(describeError(http(401)).message).toMatch(/sign in again/i);
  });

  it('never throws on something that is not an HTTP error', () => {
    expect(describeError(new Error('boom')).message).toBe('Unexpected error.');
    expect(describeError(null).message).toBe('Unexpected error.');
  });
});

describe('failureText', () => {
  it.each(['INSUFFICIENT_FUNDS', 'NOT_AUTHORIZED', 'RISK_REJECTED', 'HOLD_EXPIRED', 'CUSTOMER_BLOCKED'])('explains %s', (code) => {
    expect(failureText(code)).not.toMatch(/could not be completed/);
  });

  it('still produces a message for a code it does not know', () => {
    expect(failureText('SOMETHING_NEW')).toMatch(/no money was moved/i);
    expect(failureText(undefined)).toMatch(/no money was moved/i);
  });

  it('says money was not moved for refusals decided by the saga', () => {
    expect(failureText('RISK_REJECTED')).toMatch(/no money was moved/i);
    expect(failureText('HOLD_EXPIRED')).toMatch(/no money was moved/i);
  });
});
