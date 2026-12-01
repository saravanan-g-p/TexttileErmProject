import { Routes } from '@angular/router';
import { docRoutes } from '../../core/doc-routes';
import { P } from '../../core/permissions';
import {
  DEBIT_NOTES,
  GRNS,
  INVOICES,
  PURCHASE_ORDERS,
  PURCHASE_RETURNS,
} from './purchasing.resources';

const READ = [
  P.PURCHASE_ORDER_MANAGE,
  P.PURCHASE_ORDER_APPROVE,
  P.PURCHASE_GRN_POST,
  P.PURCHASE_QC_RECORD,
  P.PURCHASE_RETURN_MANAGE,
  P.PURCHASE_INVOICE_MANAGE,
];

export const PURCHASING_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'orders' },
  ...docRoutes(
    'orders',
    PURCHASE_ORDERS,
    () => import('./po-editor/po-editor').then((m) => m.PoEditor),
    ...READ,
  ),
  ...docRoutes(
    'grns',
    GRNS,
    () => import('./grn-editor/grn-editor').then((m) => m.GrnEditor),
    ...READ,
  ),
  ...docRoutes(
    'invoices',
    INVOICES,
    () => import('./invoice-editor/invoice-editor').then((m) => m.InvoiceEditor),
    P.PURCHASE_INVOICE_MANAGE,
  ),
  ...docRoutes(
    'returns',
    PURCHASE_RETURNS,
    () => import('./return-editor/return-editor').then((m) => m.ReturnEditor),
    ...READ,
  ),
  ...docRoutes(
    'debit-notes',
    DEBIT_NOTES,
    () => import('./debit-note-editor/debit-note-editor').then((m) => m.DebitNoteEditor),
    ...READ,
  ),
];
