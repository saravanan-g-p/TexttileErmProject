import { Lookups } from '@erp/shared';
import { Choice, ResourceDef } from '../../core/resource/resource';
import { P } from '../../core/permissions';

const SITE_FILTER = {
  key: 'locationId',
  label: 'Site',
  type: 'lookup' as const,
  lookup: (l: Lookups) => l.sites(),
};

export const ADJUSTMENT_REASONS: Choice[] = [
  { value: 'OPENING_STOCK', label: 'Opening stock' },
  { value: 'COUNT_DIFFERENCE', label: 'Count difference' },
  { value: 'DAMAGE', label: 'Damage' },
  { value: 'THEFT', label: 'Theft' },
  { value: 'FOUND', label: 'Found' },
  { value: 'OTHER', label: 'Other' },
];

export const STOCK_ADJUSTMENTS: ResourceDef = {
  title: 'Stock adjustments',
  singular: 'adjustment',
  eyebrow: 'Inventory',
  api: 'inventory-sales/v1/stock-adjustments',
  route: '/inventory/adjustments',
  managePermission: P.INVENTORY_ADJUST,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'requestedAt', label: 'Requested', type: 'datetime' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'reasonCode', label: 'Reason', type: 'status' },
    {
      key: 'lines',
      label: 'Lines',
      type: 'number',
      value: (r) => (r['lines'] as unknown[] | undefined)?.length ?? 0,
    },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    SITE_FILTER,
    {
      key: 'status',
      label: 'Status',
      type: 'select',
      options: [
        { value: 'PENDING', label: 'Pending approval' },
        { value: 'APPROVED', label: 'Approved' },
        { value: 'REJECTED', label: 'Rejected' },
      ],
    },
  ],
  fields: [],
};

export const TRANSFERS: ResourceDef = {
  title: 'Stock transfers',
  singular: 'transfer',
  eyebrow: 'Inventory',
  api: 'inventory-sales/v1/transfers',
  route: '/inventory/transfers',
  managePermission: P.TRANSFER_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'requestedAt', label: 'Requested', type: 'datetime' },
    { key: 'fromCode', label: 'From', type: 'mono' },
    { key: 'toCode', label: 'To', type: 'mono' },
    { key: 'dispatchedAt', label: 'Dispatched', type: 'datetime' },
    { key: 'receivedAt', label: 'Received', type: 'datetime' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    SITE_FILTER,
    {
      key: 'status',
      label: 'Status',
      type: 'select',
      options: [
        { value: 'REQUESTED', label: 'Requested' },
        { value: 'DISPATCHED', label: 'In transit' },
        { value: 'RECEIVED', label: 'Received' },
        { value: 'CANCELLED', label: 'Cancelled' },
      ],
    },
  ],
  fields: [],
};
