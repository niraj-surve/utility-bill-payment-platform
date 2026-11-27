import { Routes } from '@angular/router';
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
    ],
  },
  { path: '**', redirectTo: '' },
];
