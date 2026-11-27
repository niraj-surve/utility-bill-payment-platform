import { Routes } from '@angular/router';
import { billerOnly, staffOnly, supervisorOnly } from './core/role.guards';
import { staffGuard } from './core/staff.guard';

/** Console routes (UI/UX Design: back-office console). Lazy-loaded per area. */
export const routes: Routes = [
  { path: 'login', title: 'Sign in · BillPay Console', loadComponent: () => import('./auth/login').then((m) => m.Login) },
  {
    path: '',
    canActivate: [staffGuard],
    loadComponent: () => import('./shell/shell').then((m) => m.Shell),
    children: [
      { path: '', pathMatch: 'full', title: 'Console · BillPay', loadComponent: () => import('./home/home').then((m) => m.Home) },
      { path: 'queue', canActivate: [staffOnly], title: 'Work queue', loadComponent: () => import('./queue/queue').then((m) => m.Queue) },
      { path: 'payments', canActivate: [staffOnly], title: 'Payments', loadComponent: () => import('./payments/payment-search').then((m) => m.PaymentSearch) },
      { path: 'payments/:id', canActivate: [staffOnly], title: 'Payment', loadComponent: () => import('./payments/payment-detail').then((m) => m.PaymentDetail) },
      { path: 'refunds', canActivate: [staffOnly], title: 'Refund approvals', loadComponent: () => import('./refunds/refund-approvals').then((m) => m.RefundApprovals) },
      { path: 'disputes', canActivate: [staffOnly], title: 'Disputes', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeList) },
      { path: 'disputes/:id', canActivate: [staffOnly], title: 'Dispute', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeDetail) },
      { path: 'reconciliation', canActivate: [staffOnly], title: 'Reconciliation', loadComponent: () => import('./reconciliation/reconciliation').then((m) => m.ReconRuns) },
      { path: 'reconciliation/:id', canActivate: [staffOnly], title: 'Reconciliation items', loadComponent: () => import('./reconciliation/reconciliation').then((m) => m.ReconItems) },
      { path: 'billers', canActivate: [staffOnly], title: 'Billers', loadComponent: () => import('./admin/admin').then((m) => m.Billers) },
      { path: 'jobs', canActivate: [staffOnly], title: 'Jobs', loadComponent: () => import('./admin/admin').then((m) => m.Jobs) },
      { path: 'users', canActivate: [supervisorOnly], title: 'Users', loadComponent: () => import('./admin/admin').then((m) => m.Users) },
      { path: 'audit', canActivate: [supervisorOnly], title: 'Audit trail', loadComponent: () => import('./admin/admin').then((m) => m.Audit) },
      { path: 'biller', canActivate: [billerOnly], title: 'My biller', loadComponent: () => import('./biller/biller').then((m) => m.BillerHome) },
      { path: 'biller/disputes', canActivate: [billerOnly], title: 'Disputes', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeList) },
      { path: 'biller/disputes/:id', canActivate: [billerOnly], title: 'Dispute', loadComponent: () => import('./disputes/disputes').then((m) => m.DisputeDetail) },
    ],
  },
  { path: '**', redirectTo: '' },
];
