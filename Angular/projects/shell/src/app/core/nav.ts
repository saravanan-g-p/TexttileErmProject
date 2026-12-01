import { P } from './permissions';

export interface NavItem {
  readonly label: string;
  readonly path: string;
  /** Shown when the user holds any of these; empty means every signed-in user. */
  readonly permissions: readonly string[];
}

export interface NavGroup {
  readonly label: string;
  readonly items: readonly NavItem[];
}

/** The back-office navigation. Each entry appears only to users who can open it. */
export const NAV: readonly NavGroup[] = [
  {
    label: 'Sales',
    items: [
      {
        label: 'Point of sale',
        path: '/pos',
        permissions: [P.POS_BILL_CREATE, P.POS_RETURN_CREATE, P.POS_DAY_CLOSE],
      },
      {
        label: 'Customers',
        path: '/partners/customers',
        permissions: [P.CUSTOMER_MANAGE, P.POS_BILL_CREATE],
      },
    ],
  },
  {
    label: 'Purchasing',
    items: [
      {
        label: 'Purchase orders',
        path: '/purchasing/orders',
        permissions: [P.PURCHASE_ORDER_MANAGE, P.PURCHASE_ORDER_APPROVE],
      },
      {
        label: 'Goods receipts',
        path: '/purchasing/grns',
        permissions: [P.PURCHASE_GRN_POST, P.PURCHASE_QC_RECORD],
      },
      {
        label: 'Purchase returns',
        path: '/purchasing/returns',
        permissions: [P.PURCHASE_RETURN_MANAGE],
      },
      {
        label: 'Debit notes',
        path: '/purchasing/debit-notes',
        permissions: [P.PURCHASE_RETURN_MANAGE, P.PURCHASE_INVOICE_MANAGE],
      },
      {
        label: 'Vendor invoices',
        path: '/purchasing/invoices',
        permissions: [P.PURCHASE_INVOICE_MANAGE],
      },
      {
        label: 'Vendors',
        path: '/partners/vendors',
        permissions: [P.VENDOR_MANAGE, P.PURCHASE_ORDER_MANAGE],
      },
    ],
  },
  {
    label: 'Inventory',
    items: [
      { label: 'Stock on hand', path: '/inventory/stock', permissions: [P.INVENTORY_VIEW] },
      { label: 'Stock ledger', path: '/inventory/ledger', permissions: [P.INVENTORY_VIEW] },
      { label: 'Find a label', path: '/inventory/scan', permissions: [P.INVENTORY_VIEW] },
      {
        label: 'Adjustments',
        path: '/inventory/adjustments',
        permissions: [P.INVENTORY_ADJUST, P.INVENTORY_ADJUST_APPROVE],
      },
      {
        label: 'Transfers',
        path: '/inventory/transfers',
        permissions: [P.TRANSFER_MANAGE, P.TRANSFER_DISPATCH, P.TRANSFER_RECEIVE],
      },
      {
        label: 'Production',
        path: '/manufacturing/orders',
        permissions: [P.MFG_ORDER_MANAGE, P.MFG_ORDER_COMPLETE],
      },
    ],
  },
  {
    label: 'Finance',
    items: [
      {
        label: 'Vendor balances',
        path: '/finance/vendors',
        permissions: [P.FINANCE_VIEW, P.FINANCE_PAYMENT_RECORD],
      },
      {
        label: 'Vendor payments',
        path: '/finance/payments',
        permissions: [P.FINANCE_VIEW, P.FINANCE_PAYMENT_RECORD],
      },
      {
        label: 'Vouchers and export',
        path: '/finance/vouchers',
        permissions: [P.FINANCE_VIEW, P.FINANCE_VOUCHER_EXPORT],
      },
    ],
  },
  {
    label: 'Reports',
    items: [
      {
        label: 'Sales summary',
        path: '/reports/sales-summary',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Receipts by mode',
        path: '/reports/receipts',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Sales register',
        path: '/reports/sales-register',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Day closes',
        path: '/reports/day-closes',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Purchase register',
        path: '/reports/purchase-register',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Vendor ageing',
        path: '/reports/vendor-ageing',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Production costs',
        path: '/reports/production',
        permissions: [P.REPORT_VIEW, P.FINANCE_VIEW],
      },
      {
        label: 'Stock valuation',
        path: '/reports/stock-valuation',
        permissions: [P.INVENTORY_VIEW],
      },
    ],
  },
  {
    label: 'Catalog',
    items: [
      { label: 'Products', path: '/catalog/products', permissions: [] },
      { label: 'Prices', path: '/catalog/prices', permissions: [] },
      { label: 'Categories', path: '/catalog/categories', permissions: [] },
      { label: 'Brands', path: '/catalog/brands', permissions: [] },
      { label: 'Units of measure', path: '/catalog/uoms', permissions: [] },
    ],
  },
  {
    label: 'Setup',
    items: [
      {
        label: 'Legal entities',
        path: '/setup/legal-entities',
        permissions: [P.ORG_LEGAL_ENTITY_MANAGE],
      },
      {
        label: 'Tax registrations',
        path: '/setup/tax-registrations',
        permissions: [P.ORG_TAX_REGISTRATION_MANAGE],
      },
      { label: 'Locations', path: '/setup/locations', permissions: [P.ORG_LOCATION_MANAGE] },
      { label: 'Users', path: '/setup/users', permissions: [P.ACCESS_USER_MANAGE] },
      { label: 'Roles', path: '/setup/roles', permissions: [P.ACCESS_ROLE_MANAGE] },
      {
        label: 'Payment methods',
        path: '/setup/payment-methods',
        permissions: [P.SETTINGS_MANAGE],
      },
    ],
  },
];
