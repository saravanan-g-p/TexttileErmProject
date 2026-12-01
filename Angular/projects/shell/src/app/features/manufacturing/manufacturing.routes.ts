import { Routes } from '@angular/router';
import { docRoutes } from '../../core/doc-routes';
import { P } from '../../core/permissions';
import { PRODUCTION_ORDERS } from './manufacturing.resources';

export const MANUFACTURING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'orders' },
  ...docRoutes(
    'orders',
    PRODUCTION_ORDERS,
    () => import('./production-editor/production-editor').then((m) => m.ProductionEditor),
    P.MFG_ORDER_MANAGE,
    P.MFG_ORDER_COMPLETE,
    P.INVENTORY_VIEW,
  ),
];
