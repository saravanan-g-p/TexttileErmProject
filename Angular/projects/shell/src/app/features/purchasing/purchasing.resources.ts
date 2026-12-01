import { Lookups } from '@erp/shared';
import { Choice, ResourceDef } from '../../core/resource/resource';
import { P } from '../../core/permissions';

const VENDOR_FILTER = {
  key: 'vendorId',
  label: 'Vendor',
  type: 'lookup' as const,
  lookup: (l: Lookups) => l.vendors(),
};
const SITE_FILTER = {
  key: 'locationId',
  label: 'Site',
  type: 'lookup' as const,
  lookup: (l: Lookups) => l.sites(),
};

const choices = (...values: string[]): Choice[] =>
  values.map((value) => ({
    value,
    label: value.charAt(0) + value.slice(1).toLowerCase().replace(/_/g, ' '),
  }));

export const ORDER_STATUSES = choices(
  'DRAFT',
  'SUBMITTED',
  'APPROVED',
  'PARTIALLY_RECEIVED',
  'RECEIVED',
  'CLOSED',
  'CANCELLED',
);

export const DEBIT_NOTE_REASONS: Choice[] = [
  { value: 'PRICE_DIFFERENCE', label: 'Price difference' },
  { value: 'SHORTAGE', label: 'Shortage' },
  { value: 'DAMAGED_GOODS', label: 'Damaged goods' },
  { value: 'OTHER', label: 'Other' },
];

export const PURCHASE_ORDERS: ResourceDef = {
  title: 'Purchase orders',
  singular: 'purchase order',
  eyebrow: 'Purchasing',
  api: 'purchase/v1/purchase-orders',
  route: '/purchasing/orders',
  managePermission: P.PURCHASE_ORDER_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono', value: (r) => r['number'] ?? 'Draft' },
    { key: 'orderDate', label: 'Date', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'expectedDate', label: 'Expected', type: 'date' },
    { key: 'totalValue', label: 'Value', type: 'money' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    { key: 'q', label: 'Search', type: 'search' },
    VENDOR_FILTER,
    SITE_FILTER,
    { key: 'status', label: 'Status', type: 'select', options: ORDER_STATUSES },
  ],
  fields: [],
};

export const GRNS: ResourceDef = {
  title: 'Goods receipts',
  singular: 'goods receipt',
  eyebrow: 'Purchasing',
  api: 'purchase/v1/grns',
  route: '/purchasing/grns',
  managePermission: P.PURCHASE_GRN_POST,
  columns: [
    { key: 'number', label: 'Number', type: 'mono', value: (r) => r['number'] ?? 'Draft' },
    { key: 'receivedDate', label: 'Received', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'orderNumber', label: 'Order', type: 'mono' },
    { key: 'vendorDocumentNo', label: 'Vendor doc.', type: 'mono' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'qcStatus', label: 'QC', type: 'status' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    { key: 'q', label: 'Search', type: 'search' },
    VENDOR_FILTER,
    SITE_FILTER,
    {
      key: 'status',
      label: 'Status',
      type: 'select',
      options: choices('DRAFT', 'POSTED', 'CANCELLED'),
    },
  ],
  fields: [],
};

export const INVOICES: ResourceDef = {
  title: 'Purchase invoices',
  singular: 'purchase invoice',
  eyebrow: 'Purchasing',
  api: 'purchase/v1/invoices',
  route: '/purchasing/invoices',
  managePermission: P.PURCHASE_INVOICE_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono', value: (r) => r['number'] ?? 'Draft' },
    { key: 'vendorInvoiceNo', label: 'Vendor invoice', type: 'mono' },
    { key: 'invoiceDate', label: 'Date', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'dueDate', label: 'Due', type: 'date' },
    { key: 'total', label: 'Total', type: 'money' },
    { key: 'matchStatus', label: 'Match', type: 'status' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    VENDOR_FILTER,
    {
      key: 'status',
      label: 'Status',
      type: 'select',
      options: choices('DRAFT', 'POSTED', 'CANCELLED'),
    },
  ],
  fields: [],
};

export const PURCHASE_RETURNS: ResourceDef = {
  title: 'Purchase returns',
  singular: 'purchase return',
  eyebrow: 'Purchasing',
  api: 'purchase/v1/purchase-returns',
  route: '/purchasing/returns',
  managePermission: P.PURCHASE_RETURN_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'returnDate', label: 'Date', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'grnNumber', label: 'GRN', type: 'mono' },
    { key: 'reason', label: 'Reason' },
    { key: 'totalValue', label: 'Value', type: 'money' },
    { key: 'debitNoteNumber', label: 'Debit note', type: 'mono' },
  ],
  filters: [VENDOR_FILTER],
  fields: [],
};

export const DEBIT_NOTES: ResourceDef = {
  title: 'Debit notes',
  singular: 'debit note',
  eyebrow: 'Purchasing',
  api: 'purchase/v1/debit-notes',
  route: '/purchasing/debit-notes',
  managePermission: P.PURCHASE_INVOICE_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'noteDate', label: 'Date', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'reasonCode', label: 'Reason', type: 'status' },
    { key: 'amount', label: 'Amount', type: 'money' },
    { key: 'taxAmount', label: 'Tax', type: 'money' },
    { key: 'total', label: 'Total', type: 'money' },
  ],
  filters: [VENDOR_FILTER],
  fields: [],
};
