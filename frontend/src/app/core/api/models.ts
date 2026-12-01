/** Wire types of the nextBank APIs. Money is ALWAYS a decimal string: it is never parsed into a JS number. */
export interface Money {
  amount: string;
  currency: string;
}

export interface Account {
  id: string;
  customerId: string;
  currency: string;
  status: 'OPEN' | 'FROZEN' | 'CLOSED';
  balance: Money;
  reserved: Money;
  available: Money;
  openedAt: string;
}

export interface Page<T> {
  items: T[];
  next?: string;
  nextCursor?: string;
}

export interface Entry {
  entryId: string;
  transactionId: string;
  reference: string;
  type: string;
  direction: 'CREDIT' | 'DEBIT';
  amount: Money;
  createdAt: string;
}

export type TransferStatus = 'PENDING' | 'COMPLETED' | 'FAILED';
export type SagaStage = 'RESERVE' | 'ASSESS' | 'SETTLE' | 'RELEASE';

export interface Transfer {
  id: string;
  fromAccountId: string;
  toAccountId: string;
  amount: Money;
  status: TransferStatus;
  failureCode?: string;
  ledgerTransactionId?: string;
  createdAt: string;
  updatedAt: string;
  stage?: SagaStage;
}

export interface Customer {
  id: string;
  fullName: string;
  email: string;
  status: 'ACTIVE' | 'BLOCKED';
  createdAt: string;
  updatedAt: string;
}
