import { Routes } from '@angular/router';
import { customerGuard } from './core/auth.guard';

/**
 * Portal routes (UI/UX Design: screen inventory). Each feature is lazy-loaded: its code is
 * downloaded only when the customer first opens it, which keeps the first page fast.
 */
export const routes: Routes = [
  { path: 'login', title: 'Sign in · BillPay', loadComponent: () => import('./auth/login').then((m) => m.Login) },
  { path: 'register', title: 'Create account · BillPay', loadComponent: () => import('./auth/register').then((m) => m.Register) },
  {
    path: '',
    canActivate: [customerGuard],
    loadComponent: () => import('./shell/shell').then((m) => m.Shell),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'accounts' },
      { path: 'accounts', title: 'My accounts · BillPay', loadComponent: () => import('./accounts/accounts').then((m) => m.Accounts) },
      { path: 'accounts/new', title: 'Link an account · BillPay', loadComponent: () => import('./accounts/link-account').then((m) => m.LinkAccount) },
      { path: 'pay/:billId', title: 'Pay your bill · BillPay', loadComponent: () => import('./payments/pay-bill').then((m) => m.PayBill) },
      { path: 'payments', title: 'My payments · BillPay', loadComponent: () => import('./payments/payment-history').then((m) => m.PaymentHistory) },
      { path: 'payments/:id', title: 'Payment status · BillPay', loadComponent: () => import('./payments/payment-status').then((m) => m.PaymentStatus) },
      { path: 'disputes', title: 'My disputes · BillPay', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeList) },
      { path: 'disputes/new', title: 'Report a problem · BillPay', loadComponent: () => import('./disputes/disputes').then((m) => m.RaiseDispute) },
      { path: 'disputes/:id', title: 'Dispute · BillPay', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeThread) },
      { path: 'notifications', title: 'Notifications · BillPay', loadComponent: () => import('./notifications/inbox').then((m) => m.Inbox) },
      { path: 'settings/reminders', title: 'Reminders · BillPay', loadComponent: () => import('./notifications/reminder-settings').then((m) => m.ReminderSettings) },
      { path: 'accounts/:id/bills', title: 'Bills · BillPay', loadComponent: () => import('./bills/account-bills').then((m) => m.AccountBills) },
    ],
  },
  { path: '**', redirectTo: '' },
];
