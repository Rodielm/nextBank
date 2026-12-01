import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Account, Customer, Entry, Money, Page, Transfer } from './models';

/** Thin typed access to the services through the same-origin proxy (/api/...). No logic lives here. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  // ---- customer profile
  profile(): Observable<Customer> {
    return this.http.get<Customer>('/api/v1/customers/me');
  }
  saveProfile(fullName: string, email: string): Observable<Customer> {
    return this.http.put<Customer>('/api/v1/customers/me', { fullName, email });
  }

  // ---- accounts
  accounts(after?: string): Observable<Page<Account>> {
    return this.http.get<Page<Account>>('/api/v1/accounts', { params: this.params({ after, limit: 50 }) });
  }
  accountsOf(customerId: string): Observable<Page<Account>> {
    return this.http.get<Page<Account>>('/api/v1/accounts', { params: this.params({ customerId, limit: 100 }) });
  }
  account(id: string): Observable<Account> {
    return this.http.get<Account>(`/api/v1/accounts/${id}`);
  }
  openAccount(customerId: string, currency = 'EUR'): Observable<Account> {
    return this.http.post<Account>('/api/v1/accounts', { customerId, currency });
  }
  entries(accountId: string, cursor?: string): Observable<Page<Entry>> {
    return this.http.get<Page<Entry>>(`/api/v1/accounts/${accountId}/transactions`, { params: this.params({ cursor, limit: 20 }) });
  }
  fund(accountId: string, amount: Money, idempotencyKey: string): Observable<unknown> {
    return this.http.post(`/api/v1/accounts/${accountId}/fundings`, { amount }, { headers: { 'Idempotency-Key': idempotencyKey } });
  }
  setAccountState(accountId: string, action: 'freeze' | 'unfreeze' | 'close'): Observable<Account> {
    return this.http.post<Account>(`/api/v1/admin/accounts/${accountId}/${action}`, null);
  }

  // ---- transfers
  transfers(cursor?: string): Observable<Page<Transfer>> {
    return this.http.get<Page<Transfer>>('/api/v1/transfers', { params: this.params({ cursor, limit: 20 }) });
  }
  transfer(id: string): Observable<Transfer> {
    return this.http.get<Transfer>(`/api/v1/transfers/${id}`);
  }
  createTransfer(from: string, to: string, amount: Money, idempotencyKey: string): Observable<Transfer> {
    return this.http.post<Transfer>('/api/v1/transfers', { fromAccountId: from, toAccountId: to, amount },
      { headers: { 'Idempotency-Key': idempotencyKey } });
  }

  // ---- operator
  customers(after?: string): Observable<Page<Customer>> {
    return this.http.get<Page<Customer>>('/api/v1/admin/customers', { params: this.params({ after, limit: 50 }) });
  }
  setCustomerBlocked(id: string, blocked: boolean): Observable<Customer> {
    return this.http.post<Customer>(`/api/v1/admin/customers/${id}/${blocked ? 'block' : 'unblock'}`, null);
  }

  private params(values: Record<string, string | number | undefined>): HttpParams {
    let p = new HttpParams();
    for (const [k, v] of Object.entries(values)) {
      if (v !== undefined && v !== '') {
        p = p.set(k, String(v));
      }
    }
    return p;
  }
}
