import { Routes } from '@angular/router';
import { authGuard, roleGuard } from './core/auth/auth.guard';

export const routes: Routes = [
  { path: '', pathMatch: 'full', loadComponent: () => import('./features/dashboard/dashboard').then((m) => m.Dashboard), canActivate: [authGuard] },
  { path: 'profile', loadComponent: () => import('./features/profile/profile').then((m) => m.Profile), canActivate: [roleGuard('customer')] },
  { path: 'accounts', loadComponent: () => import('./features/accounts/accounts').then((m) => m.Accounts), canActivate: [roleGuard('customer')] },
  { path: 'accounts/:id', loadComponent: () => import('./features/accounts/account-detail').then((m) => m.AccountDetail), canActivate: [authGuard] },
  { path: 'transfers', loadComponent: () => import('./features/transfers/transfer-list').then((m) => m.TransferList), canActivate: [authGuard] },
  { path: 'transfers/new', loadComponent: () => import('./features/transfers/transfer-new').then((m) => m.TransferNew), canActivate: [roleGuard('customer')] },
  { path: 'transfers/:id', loadComponent: () => import('./features/transfers/transfer-detail').then((m) => m.TransferDetail), canActivate: [authGuard] },
  { path: 'admin/customers', loadComponent: () => import('./features/admin/customers').then((m) => m.AdminCustomers), canActivate: [roleGuard('admin')] },
  { path: 'admin/accounts', loadComponent: () => import('./features/admin/accounts').then((m) => m.AdminAccounts), canActivate: [roleGuard('admin')] },
  { path: 'forbidden', loadComponent: () => import('./features/forbidden').then((m) => m.Forbidden) },
  { path: '**', loadComponent: () => import('./features/forbidden').then((m) => m.NotFound) },
];
