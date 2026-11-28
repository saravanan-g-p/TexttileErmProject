import { Routes } from '@angular/router';
import { Column, permissionGuard } from '@erp/shared';
import { P } from '../../core/permissions';
import { ReportDef } from './report';

type Row = Record<string, unknown>;
const list = (data: unknown) => (data as Row[]) ?? [];
const sum = (rows: readonly Row[], key: string) =>
  rows.reduce((total, r) => total + (Number(r[key]) || 0), 0);
const report = (def: ReportDef) => def;

const SALES_SUMMARY = report({
  title: 'Sales summary',
  description: 'Net sales, cost and margin by day and site.',
  api: 'finance-reporting/v1/reports/sales-summary',
  filters: ['range', 'site'],
  fileName: 'sales-summary',
  columns: () => [
    { key: 'businessDate', label: 'Date', type: 'date' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'bills', label: 'Bills', type: 'number' },
    { key: 'grossSales', label: 'Gross', type: 'money' },
    { key: 'discounts', label: 'Discounts', type: 'money' },
    { key: 'cancellations', label: 'Cancelled', type: 'money' },
    { key: 'returnsAmount', label: 'Returns', type: 'money' },
    { key: 'netSales', label: 'Net sales', type: 'money' },
    { key: 'costOfSales', label: 'Cost', type: 'money' },
    { key: 'grossMargin', label: 'Margin', type: 'money' },
    { key: 'marginPercent', label: 'Margin %', type: 'number' },
  ],
  rows: (data) => (data as { days: Row[] }).days ?? [],
  totals: (data) => {
    const d = data as { netSales: number; costOfSales: number; grossMargin: number; days: Row[] };
    return [
      { label: 'Bills', value: sum(d.days, 'bills'), type: 'number' },
      { label: 'Net sales', value: d.netSales },
      { label: 'Cost of sales', value: d.costOfSales },
      { label: 'Gross margin', value: d.grossMargin },
      {
        label: 'Margin',
        value: d.netSales ? Math.round((d.grossMargin / d.netSales) * 1000) / 10 : null,
        type: 'percent',
      },
    ];
  },
});

const RECEIPTS = report({
  title: 'Receipts by payment method',
  description: 'Money taken at the counter by method, less refunds.',
  api: 'finance-reporting/v1/reports/receipts',
  filters: ['range', 'site'],
  fileName: 'receipts',
  columns: () => [
    { key: 'methodCode', label: 'Method', type: 'status' },
    { key: 'received', label: 'Received', type: 'money' },
    { key: 'refunded', label: 'Refunded', type: 'money' },
    { key: 'net', label: 'Net', type: 'money' },
  ],
  rows: list,
  totals: (data) => [
    { label: 'Received', value: sum(list(data), 'received') },
    { label: 'Refunded', value: sum(list(data), 'refunded') },
    { label: 'Net', value: sum(list(data), 'net') },
  ],
});

const SALES_REGISTER = report({
  title: 'Sales register',
  description: 'Every bill, cancellation and return in the period.',
  api: 'finance-reporting/v1/reports/sales-register',
  filters: ['range', 'site'],
  fileName: 'sales-register',
  columns: () => [
    { key: 'businessDate', label: 'Date', type: 'date' },
    { key: 'docType', label: 'Type', type: 'status' },
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'gross', label: 'Gross', type: 'money' },
    { key: 'discount', label: 'Discount', type: 'money' },
    { key: 'roundOff', label: 'Round off', type: 'money' },
    { key: 'net', label: 'Net', type: 'money' },
    { key: 'cost', label: 'Cost', type: 'money' },
    { key: 'refundMode', label: 'Refund', type: 'status' },
  ],
  rows: list,
  totals: (data) => [
    { label: 'Documents', value: list(data).length, type: 'number' },
    { label: 'Net', value: sum(list(data), 'net') },
    { label: 'Cost', value: sum(list(data), 'cost') },
  ],
});

const DAY_CLOSES = report({
  title: 'Day closes',
  description: 'Counter day closes against the sales register; a mismatch needs a look.',
  api: 'finance-reporting/v1/reports/day-closes',
  filters: ['range', 'site'],
  fileName: 'day-closes',
  columns: () => [
    { key: 'businessDate', label: 'Date', type: 'date' },
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'billCount', label: 'Bills', type: 'number' },
    { key: 'netSales', label: 'Net sales', type: 'money' },
    { key: 'returnsAmount', label: 'Returns', type: 'money' },
    { key: 'cashInHand', label: 'Cash in hand', type: 'money' },
    { key: 'registerNet', label: 'Register net', type: 'money' },
    {
      key: 'matches',
      label: 'Matches',
      type: 'status',
      value: (r: Row) => (r['matches'] ? 'MATCHED' : 'MISMATCH'),
    },
  ],
  rows: list,
});

const PURCHASE_REGISTER = report({
  title: 'Purchase register',
  description: 'Posted vendor invoices and debit notes.',
  api: 'finance-reporting/v1/reports/purchase-register',
  filters: ['range', 'vendor'],
  fileName: 'purchase-register',
  columns: () => [
    { key: 'documentDate', label: 'Date', type: 'date' },
    { key: 'documentType', label: 'Type', type: 'status' },
    { key: 'number', label: 'Number', type: 'mono' },
    { key: 'vendorDocumentNo', label: 'Vendor doc.', type: 'mono' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'taxableAmount', label: 'Taxable', type: 'money' },
    { key: 'taxAmount', label: 'Tax', type: 'money' },
    { key: 'otherCharges', label: 'Other', type: 'money' },
    { key: 'total', label: 'Total', type: 'money' },
  ],
  rows: list,
  totals: (data) => [
    { label: 'Taxable', value: sum(list(data), 'taxableAmount') },
    { label: 'Tax', value: sum(list(data), 'taxAmount') },
    { label: 'Total', value: sum(list(data), 'total') },
  ],
});

interface Ageing {
  readonly buckets: string[];
  readonly vendors: (Row & { overdue: { label: string; amount: number }[] })[];
  readonly totalOutstanding: number;
  readonly totalOnAccount: number;
}

const VENDOR_AGEING = report({
  title: 'Vendor ageing',
  description: 'What is owed to each vendor by how long it is overdue.',
  api: 'finance-reporting/v1/reports/vendor-ageing',
  filters: ['asOf', 'vendor'],
  fileName: 'vendor-ageing',
  columns: (data) => [
    { key: 'vendorCode', label: 'Code', type: 'mono' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'notDue', label: 'Not due', type: 'money' },
    ...(data as Ageing).buckets.map((label, i): Column => ({
      key: `b${i}`,
      label: `${label} days`,
      type: 'money',
      value: (r: Row) => (r as Ageing['vendors'][number]).overdue[i]?.amount,
    })),
    { key: 'onAccount', label: 'On account', type: 'money' },
    { key: 'net', label: 'Net owed', type: 'money' },
  ],
  rows: (data) => (data as Ageing).vendors,
  totals: (data) => [
    { label: 'Outstanding', value: (data as Ageing).totalOutstanding },
    { label: 'On account', value: (data as Ageing).totalOnAccount },
  ],
});

const PRODUCTION = report({
  title: 'Production',
  description: 'Completed production orders with material and labour cost.',
  api: 'finance-reporting/v1/reports/production',
  filters: ['range', 'site'],
  fileName: 'production',
  columns: () => [
    { key: 'businessDate', label: 'Date', type: 'date' },
    { key: 'number', label: 'Order', type: 'mono' },
    { key: 'locationCode', label: 'Unit', type: 'mono' },
    { key: 'quantity', label: 'Made', type: 'qty' },
    { key: 'materialCost', label: 'Material', type: 'money' },
    { key: 'labourCost', label: 'Labour', type: 'money' },
    { key: 'unitCost', label: 'Unit cost', type: 'money' },
  ],
  rows: list,
  totals: (data) => [
    { label: 'Pieces made', value: sum(list(data), 'quantity'), type: 'qty' },
    { label: 'Material', value: sum(list(data), 'materialCost') },
    { label: 'Labour', value: sum(list(data), 'labourCost') },
  ],
});

const STOCK_VALUATION = report({
  title: 'Stock valuation',
  description: 'Stock on hand across all sites at moving average cost.',
  api: 'inventory-sales/v1/stock/valuation',
  filters: [],
  fileName: 'stock-valuation',
  columns: () => [
    { key: 'sku', label: 'SKU', type: 'mono' },
    { key: 'productName', label: 'Product' },
    { key: 'quantity', label: 'On hand', type: 'qty' },
    { key: 'averageCost', label: 'Average cost', type: 'money' },
    { key: 'value', label: 'Value', type: 'money' },
  ],
  rows: list,
  totals: (data) => [
    { label: 'Items', value: list(data).length, type: 'number' },
    { label: 'Stock value', value: sum(list(data), 'value') },
  ],
});

const page = () => import('./report-page/report-page').then((m) => m.ReportPage);
const route = (path: string, def: ReportDef, ...permissions: string[]) => ({
  path,
  title: `${def.title} · Textile ERP`,
  loadComponent: page,
  data: { report: def },
  canActivate: [permissionGuard(...permissions)],
});

export const REPORT_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'sales-summary' },
  route('sales-summary', SALES_SUMMARY, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('receipts', RECEIPTS, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('sales-register', SALES_REGISTER, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('day-closes', DAY_CLOSES, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('purchase-register', PURCHASE_REGISTER, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('vendor-ageing', VENDOR_AGEING, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('production', PRODUCTION, P.REPORT_VIEW, P.FINANCE_VIEW),
  route('stock-valuation', STOCK_VALUATION, P.INVENTORY_VIEW),
];
