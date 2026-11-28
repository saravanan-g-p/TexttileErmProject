import { Lookups } from '@erp/shared';
import { Choice, ResourceDef } from '../../core/resource/resource';
import { P } from '../../core/permissions';

export const PAYMENT_METHODS: Choice[] = [
  { value: 'BANK_TRANSFER', label: 'Bank transfer' },
  { value: 'CHEQUE', label: 'Cheque' },
  { value: 'UPI', label: 'UPI' },
  { value: 'CASH', label: 'Cash' },
];

export const VENDOR_PAYMENTS: ResourceDef = {
  title: 'Vendor payments',
  singular: 'payment',
  eyebrow: 'Finance',
  api: 'finance-reporting/v1/vendor-payments',
  route: '/finance/payments',
  managePermission: P.FINANCE_PAYMENT_RECORD,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'paymentDate', label: 'Date', type: 'date' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'methodCode', label: 'Method', type: 'status' },
    { key: 'reference', label: 'Reference', type: 'mono' },
    { key: 'amount', label: 'Amount', type: 'money' },
    { key: 'unallocatedAmount', label: 'On account', type: 'money' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    { key: 'vendorId', label: 'Vendor', type: 'lookup', lookup: (l: Lookups) => l.vendors() },
  ],
  fields: [],
};
