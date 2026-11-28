import { Routes } from '@angular/router';
import { permissionGuard } from '@erp/shared';
import { docRoutes } from '../../core/doc-routes';
import { P } from '../../core/permissions';
import { STOCK_ADJUSTMENTS, TRANSFERS } from './inventory.resources';

const VIEW = [
  P.INVENTORY_VIEW,
  P.INVENTORY_ADJUST,
  P.INVENTORY_ADJUST_APPROVE,
  P.TRANSFER_MANAGE,
  P.TRANSFER_DISPATCH,
  P.TRANSFER_RECEIVE,
];
const TRANSFER = [P.INVENTORY_VIEW, P.TRANSFER_MANAGE, P.TRANSFER_DISPATCH, P.TRANSFER_RECEIVE];

export const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'stock' },
  {
    path: 'stock',
    title: 'Stock on hand · Textile ERP',
    canActivate: [permissionGuard(...VIEW, P.POS_BILL_CREATE)],
    loadComponent: () => import('./stock/stock').then((m) => m.Stock),
  },
  {
    path: 'ledger',
    title: 'Stock ledger · Textile ERP',
    canActivate: [permissionGuard(P.INVENTORY_VIEW)],
    loadComponent: () => import('./ledger/ledger').then((m) => m.Ledger),
  },
  {
    path: 'scan',
    title: 'Scan a label · Textile ERP',
    canActivate: [permissionGuard(...VIEW, P.POS_BILL_CREATE)],
    loadComponent: () => import('./scan/scan').then((m) => m.Scan),
  },
  ...docRoutes(
    'adjustments',
    STOCK_ADJUSTMENTS,
    () => import('./adjustment-editor/adjustment-editor').then((m) => m.AdjustmentEditor),
    P.INVENTORY_VIEW,
    P.INVENTORY_ADJUST,
    P.INVENTORY_ADJUST_APPROVE,
  ),
  ...docRoutes(
    'transfers',
    TRANSFERS,
    () => import('./transfer-editor/transfer-editor').then((m) => m.TransferEditor),
    ...TRANSFER,
  ),
];
