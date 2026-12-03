import { HttpErrorResponse } from '@angular/common/http';

/** RFC 9457 problem document as the services send it. */
export interface Problem {
  type?: string;
  title?: string;
  detail?: string;
  status?: number;
  correlationId?: string;
  errors?: { field: string; message: string }[];
}

const FRIENDLY: Record<string, string> = {
  'insufficient-funds': 'There is not enough available money in that account.',
  'account-not-found': 'That account does not exist.',
  'customer-not-found': 'No profile yet.',
  'email-unavailable': 'That email address cannot be used.',
  'customer-blocked': 'Your profile is blocked: you cannot send money, open accounts or change your details. Please contact support.',
  'idempotency-conflict': 'This request was already sent with different details. Start a new transfer.',
  'invalid-account-state': 'The account is not in a state that allows this.',
  'business-rule-violation': 'The request breaks a business rule.',
  'invalid-request': 'Some of the data is not valid.',
  forbidden: 'You are not allowed to do that.',
};

const FAILURES: Record<string, string> = {
  INSUFFICIENT_FUNDS: 'There was not enough available money.',
  ACCOUNT_NOT_FOUND: 'One of the accounts does not exist.',
  ACCOUNT_NOT_ACTIVE: 'One of the accounts is frozen or closed.',
  REJECTED_BY_LEDGER: 'The ledger rejected the request.',
  NOT_AUTHORIZED: 'You cannot move money out of that account.',
  RISK_REJECTED: 'It was not approved by our security checks. No money was moved.',
  HOLD_EXPIRED: 'It took too long to complete. No money was moved.',
  CUSTOMER_BLOCKED: 'Your profile is blocked, so you cannot send money. No money was moved.',
  LEDGER_PROTOCOL_ERROR: 'Something went wrong on our side. No money was moved.',
};

/** A customer-readable reason for a failed transfer. Unknown codes still produce a message. */
export function failureText(code: string | undefined): string {
  return (code && FAILURES[code]) || 'It could not be completed. No money was moved.';
}

/** Turns any error into text safe to show. Raw server detail is shown only for validation problems. */
export function describeError(error: unknown): { message: string; correlationId?: string } {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0) {
      return { message: 'Cannot reach the server. Check your connection and try again.' };
    }
    const problem = (error.error ?? {}) as Problem;
    const slug = problem.type?.replace('urn:nextbank:problem:', '') ?? '';
    let message = FRIENDLY[slug];
    if (!message) {
      message = error.status === 401 ? 'Your session has expired. Sign in again.'
        : error.status >= 500 ? 'Something went wrong. Try again in a moment.'
        : problem.title ?? 'The request could not be completed.';
    }
    if (problem.errors?.length) {
      message += ' ' + problem.errors.map((e) => `${e.field}: ${e.message}`).join('; ');
    } else if (slug === 'business-rule-violation' && problem.detail) {
      message = problem.detail;
    }
    return { message, correlationId: problem.correlationId };
  }
  return { message: 'Unexpected error.' };
}

export function isProblem(error: unknown, status: number): boolean {
  return error instanceof HttpErrorResponse && error.status === status;
}
