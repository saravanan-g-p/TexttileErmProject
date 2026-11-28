import { Routes } from '@angular/router';
import { permissionGuard } from '@erp/shared';
import { docRoutes } from '../../core/doc-routes';
import { P } from '../../core/permissions';
import { VENDOR_PAYMENTS } from './finance.resources';

const VIEW = [P.FINANCE_VIEW, P.FINANCE_PAYMENT_RECORD, P.FINANCE_VOUCHER_EXPORT];

export const FINANCE_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'vendors' },
  {
    path: 'vendors',
    title: 'Vendor balances · Textile ERP',
    canActivate: [permissionGuard(...VIEW)],
    loadComponent: () => import('./vendor-balances/vendor-balances').then((m) => m.VendorBalances),
  },
  {
    path: 'vendors/:id',
    title: 'Vendor account · Textile ERP',
    canActivate: [permissionGuard(...VIEW)],
    loadComponent: () => import('./vendor-account/vendor-account').then((m) => m.VendorAccount),
  },
  ...docRoutes(
    'payments',
    VENDOR_PAYMENTS,
    () => import('./payment-editor/payment-editor').then((m) => m.PaymentEditor),
    ...VIEW,
  ),
  {
    path: 'vouchers',
    title: 'Vouchers · Textile ERP',
    canActivate: [permissionGuard(P.FINANCE_VIEW, P.FINANCE_VOUCHER_EXPORT)],
    loadComponent: () => import('./vouchers/vouchers').then((m) => m.Vouchers),
  },
];
