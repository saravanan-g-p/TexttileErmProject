import { Routes } from '@angular/router';
import { permissionGuard } from '@erp/shared';
import { POS } from './pos-api';

const ANY = [POS.BILL_CREATE, POS.BILL_CANCEL, POS.RETURN_CREATE, POS.DAY_CLOSE];

/**
 * Exposed to the shell as './routes' (federation.config.mjs) and used by the standalone POS app.
 * Paths are relative, so the shell can mount them under /pos.
 */
export const routes: Routes = [
  {
    path: '',
    title: 'Point of sale · Textile ERP',
    canActivate: [permissionGuard(...ANY)],
    loadComponent: () => import('./workspace/pos-workspace').then((m) => m.PosWorkspace),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'bill' },
      {
        path: 'bill',
        title: 'New bill · Textile ERP',
        canActivate: [permissionGuard(POS.BILL_CREATE)],
        loadComponent: () => import('./billing/billing').then((m) => m.Billing),
      },
      {
        path: 'bills',
        children: [
          {
            path: '',
            title: 'Bills · Textile ERP',
            loadComponent: () => import('./bills/bills').then((m) => m.Bills),
          },
          {
            path: ':id',
            title: 'Bill · Textile ERP',
            loadComponent: () => import('./bill-view/bill-view').then((m) => m.BillView),
          },
        ],
      },
      {
        path: 'returns',
        title: 'Returns · Textile ERP',
        canActivate: [permissionGuard(POS.RETURN_CREATE)],
        loadComponent: () => import('./returns/returns').then((m) => m.Returns),
      },
      {
        path: 'day',
        title: 'Day close · Textile ERP',
        loadComponent: () => import('./day-close/day-close').then((m) => m.DayClose),
      },
    ],
  },
];
