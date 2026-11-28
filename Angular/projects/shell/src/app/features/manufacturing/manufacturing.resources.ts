import { Lookups } from '@erp/shared';
import { ResourceDef } from '../../core/resource/resource';
import { P } from '../../core/permissions';

export const PRODUCTION_ORDERS: ResourceDef = {
  title: 'Production orders',
  singular: 'production order',
  eyebrow: 'Manufacturing',
  api: 'inventory-sales/v1/production-orders',
  route: '/manufacturing/orders',
  managePermission: P.MFG_ORDER_MANAGE,
  columns: [
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'createdAt', label: 'Created', type: 'datetime' },
    { key: 'locationCode', label: 'Unit', type: 'mono' },
    { key: 'outputSku', label: 'Output', type: 'mono' },
    { key: 'outputName', label: 'Product' },
    { key: 'plannedQuantity', label: 'Planned', type: 'qty' },
    { key: 'completedQuantity', label: 'Made', type: 'qty' },
    { key: 'unitCost', label: 'Unit cost', type: 'money' },
    { key: 'status', label: 'Status', type: 'status' },
  ],
  filters: [
    { key: 'locationId', label: 'Unit', type: 'lookup', lookup: (l: Lookups) => l.sites() },
    {
      key: 'status',
      label: 'Status',
      type: 'select',
      options: [
        { value: 'DRAFT', label: 'Draft' },
        { value: 'RELEASED', label: 'Released' },
        { value: 'IN_PROGRESS', label: 'In progress' },
        { value: 'COMPLETED', label: 'Completed' },
        { value: 'CANCELLED', label: 'Cancelled' },
      ],
    },
  ],
  fields: [],
};
