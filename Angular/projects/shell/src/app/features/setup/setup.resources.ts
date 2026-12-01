import { Api, Lookups } from '@erp/shared';
import { map } from 'rxjs';
import { Choice, FieldDef, ResourceDef } from '../../core/resource/resource';
import { P } from '../../core/permissions';

const CODE = '[A-Z0-9][A-Z0-9-]{0,19}';
const CODE_HINT = 'Up to 20 capital letters, digits or hyphens.';
const STATE_HINT = 'Two-digit GST state code, such as 33 for Tamil Nadu.';
const ACTIVE_FILTER = {
  key: 'active',
  label: 'Status',
  type: 'select' as const,
  options: [
    { value: 'true', label: 'Active' },
    { value: 'false', label: 'Inactive' },
  ],
};
const SEARCH = { key: 'q', label: 'Search', type: 'search' as const };

export const SITE_TYPE_OPTIONS: Choice[] = [
  { value: 'HEAD_OFFICE', label: 'Head office' },
  { value: 'WAREHOUSE', label: 'Warehouse' },
  { value: 'BRANCH', label: 'Branch' },
  { value: 'MANUFACTURING', label: 'Manufacturing unit' },
];

const TRACKING: Choice[] = [
  { value: 'NONE', label: 'Not tracked (quantity only)' },
  { value: 'ROLL', label: 'Roll (fabric, by metre)' },
  { value: 'PIECE', label: 'Piece (one label per item)' },
  { value: 'LOT', label: 'Lot' },
];

const ITEM_TYPES: Choice[] = [
  { value: 'FINISHED', label: 'Finished goods' },
  { value: 'FABRIC', label: 'Fabric' },
  { value: 'RAW_MATERIAL', label: 'Raw material' },
  { value: 'TRIM', label: 'Trim' },
];

const address: FieldDef[] = [
  {
    key: 'address.line1',
    label: 'Address line 1',
    type: 'text',
    required: true,
    maxLength: 200,
    wide: true,
  },
  { key: 'address.line2', label: 'Address line 2', type: 'text', maxLength: 200, wide: true },
  { key: 'address.city', label: 'City', type: 'text', required: true, maxLength: 100 },
  {
    key: 'address.pincode',
    label: 'PIN code',
    type: 'text',
    required: true,
    pattern: '[1-9][0-9]{5}',
  },
];

const uoms = (api: Api) =>
  api
    .get<{ items: { code: string; name: string }[] }>('master-data/v1/uoms')
    .pipe(
      map((list) => list.items.map((u) => ({ value: u.code, label: `${u.code} · ${u.name}` }))),
    );

const sites = (api: Api) =>
  api
    .get<{ items: { id: string; code: string; name: string; locationType: string }[] }>(
      'master-data/v1/locations',
      { active: true, size: 200 },
    )
    .pipe(
      map((page) =>
        page.items
          .filter((l) => SITE_TYPE_OPTIONS.some((t) => t.value === l.locationType))
          .map((l) => ({ value: l.id, label: `${l.code} · ${l.name}` })),
      ),
    );

export const LEGAL_ENTITIES: ResourceDef = {
  title: 'Legal entities',
  singular: 'legal entity',
  eyebrow: 'Organisation',
  api: 'master-data/v1/legal-entities',
  route: '/setup/legal-entities',
  managePermission: P.ORG_LEGAL_ENTITY_MANAGE,
  activation: true,
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'legalName', label: 'Legal name' },
    { key: 'pan', label: 'PAN', type: 'mono' },
    { key: 'fyStartMonth', label: 'FY starts (month)', type: 'number' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'legalName', label: 'Legal name', type: 'text', required: true, maxLength: 200 },
    {
      key: 'pan',
      label: 'PAN',
      type: 'text',
      createOnly: true,
      uppercase: true,
      pattern: '[A-Za-z]{5}[0-9]{4}[A-Za-z]',
    },
    {
      key: 'fyStartMonth',
      label: 'Financial year starts in month',
      type: 'number',
      createOnly: true,
      min: 1,
      max: 12,
      defaultValue: 4,
    },
  ],
};

export const TAX_REGISTRATIONS: ResourceDef = {
  title: 'Tax registrations',
  singular: 'tax registration',
  eyebrow: 'Organisation',
  api: 'master-data/v1/tax-registrations',
  route: '/setup/tax-registrations',
  managePermission: P.ORG_TAX_REGISTRATION_MANAGE,
  columns: [
    { key: 'gstin', label: 'GSTIN', type: 'mono' },
    { key: 'stateCode', label: 'State' },
    { key: 'registrationType', label: 'Type' },
    { key: 'effectiveFrom', label: 'From', type: 'date' },
    { key: 'effectiveTo', label: 'To', type: 'date' },
  ],
  fields: [
    {
      key: 'legalEntityId',
      label: 'Legal entity',
      type: 'lookup',
      required: true,
      createOnly: true,
      lookup: (l: Lookups) => l.coded('master-data/v1/legal-entities'),
    },
    {
      key: 'gstin',
      label: 'GSTIN',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: '[0-9A-Za-z]{15}',
    },
    {
      key: 'stateCode',
      label: 'State code',
      type: 'text',
      required: true,
      createOnly: true,
      pattern: '[0-9]{2}',
      hint: STATE_HINT,
    },
    {
      key: 'registrationType',
      label: 'Registration type',
      type: 'text',
      required: true,
      uppercase: true,
      defaultValue: 'REGULAR',
      hint: '[PENDING-P2] As advised by the CA, for example REGULAR.',
    },
    {
      key: 'effectiveFrom',
      label: 'Effective from',
      type: 'date',
      required: true,
      createOnly: true,
    },
    { key: 'effectiveTo', label: 'Effective to', type: 'date' },
  ],
};

export const LOCATIONS: ResourceDef = {
  title: 'Locations',
  singular: 'location',
  eyebrow: 'Organisation',
  api: 'master-data/v1/locations',
  route: '/setup/locations',
  managePermission: P.ORG_LOCATION_MANAGE,
  activation: true,
  filters: [
    SEARCH,
    { key: 'type', label: 'Type', type: 'select', options: SITE_TYPE_OPTIONS },
    ACTIVE_FILTER,
  ],
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'locationType', label: 'Type', type: 'status' },
    { key: 'stateCode', label: 'State' },
    { key: 'city', label: 'City', value: (r) => (r['address'] as { city?: string } | null)?.city },
    { key: 'stockHolding', label: 'Holds stock', type: 'bool' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 120 },
    {
      key: 'locationType',
      label: 'Type',
      type: 'select',
      required: true,
      createOnly: true,
      options: SITE_TYPE_OPTIONS,
      hint: 'Quarantine, damaged and in-transit areas are created with the site.',
    },
    {
      key: 'legalEntityId',
      label: 'Legal entity',
      type: 'lookup',
      required: true,
      createOnly: true,
      lookup: (l) => l.coded('master-data/v1/legal-entities'),
    },
    {
      key: 'taxRegistrationId',
      label: 'Tax registration',
      type: 'lookup',
      lookup: (l) => l.coded('master-data/v1/tax-registrations'),
    },
    {
      key: 'stateCode',
      label: 'State code',
      type: 'text',
      required: true,
      pattern: '[0-9]{2}',
      hint: STATE_HINT,
    },
    ...address,
    { key: 'stockHolding', label: 'Holds stock', type: 'checkbox', defaultValue: true },
  ],
};

export const USERS: ResourceDef = {
  title: 'Users',
  singular: 'user',
  eyebrow: 'Access',
  api: 'master-data/v1/users',
  route: '/setup/users',
  managePermission: P.ACCESS_USER_MANAGE,
  activation: true,
  filters: [SEARCH, ACTIVE_FILTER],
  columns: [
    { key: 'username', label: 'Username', type: 'mono' },
    { key: 'displayName', label: 'Name' },
    { key: 'allLocations', label: 'All locations', type: 'bool' },
    { key: 'lastLoginAt', label: 'Last sign-in', type: 'datetime' },
    { key: 'locked', label: 'Locked', type: 'bool' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'username',
      label: 'Username',
      type: 'text',
      required: true,
      createOnly: true,
      maxLength: 40,
      pattern: '[a-z0-9][a-z0-9._-]{2,39}',
      hint: '3 to 40 lower-case letters, digits, dots, hyphens or underscores.',
    },
    { key: 'displayName', label: 'Name', type: 'text', required: true, maxLength: 120 },
    {
      key: 'password',
      label: 'First password',
      type: 'password',
      required: true,
      createOnly: true,
      hint: 'The user must change it at first sign-in. 8+ characters with a letter and a digit.',
    },
    {
      key: 'roleIds',
      label: 'Roles',
      type: 'checklist',
      required: true,
      optionsFrom: (api) =>
        api
          .get<{ id: string; name: string; active: boolean }[]>('master-data/v1/roles')
          .pipe(
            map((roles) =>
              roles.filter((r) => r.active).map((r) => ({ value: r.id, label: r.name })),
            ),
          ),
    },
    { key: 'allLocations', label: 'Can work at every location', type: 'checkbox' },
    { key: 'locationIds', label: 'Locations', type: 'checklist', optionsFrom: sites },
    {
      key: 'defaultLocationId',
      label: 'Default location',
      type: 'lookup',
      lookup: (l) => l.sites(),
    },
  ],
  actions: [
    {
      label: 'Reset password',
      suffix: ':reset-password',
      permission: P.ACCESS_USER_MANAGE,
      prompt: 'New temporary password (8+ characters, a letter and a digit)',
      bodyKey: 'newPassword',
      sendVersion: false,
    },
    {
      label: 'Unlock',
      suffix: ':unlock',
      permission: P.ACCESS_USER_MANAGE,
      sendVersion: false,
      visible: (r) => r['locked'] === true,
    },
  ],
};

export const ROLES: ResourceDef = {
  title: 'Roles',
  singular: 'role',
  eyebrow: 'Access',
  api: 'master-data/v1/roles',
  route: '/setup/roles',
  managePermission: P.ACCESS_ROLE_MANAGE,
  activation: true,
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'description', label: 'Description' },
    {
      key: 'permissions',
      label: 'Permissions',
      type: 'number',
      value: (r) => (r['permissions'] as unknown[] | undefined)?.length ?? 0,
    },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: '[A-Z][A-Z0-9_]{1,39}',
      hint: 'Capital letters, digits and underscore, such as STORE_MANAGER.',
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 80 },
    { key: 'description', label: 'Description', type: 'text', maxLength: 300, wide: true },
    {
      key: 'permissions',
      label: 'Permissions',
      type: 'checklist',
      required: true,
      optionsFrom: (api) =>
        api
          .get<{ name: string; permissions: { code: string; label: string }[] }[]>(
            'master-data/v1/permissions',
          )
          .pipe(
            map((groups) =>
              groups.flatMap((g) =>
                g.permissions.map((p) => ({ value: p.code, label: p.label, group: g.name })),
              ),
            ),
          ),
    },
  ],
};

export const PAYMENT_METHODS: ResourceDef = {
  title: 'Payment methods',
  singular: 'payment method',
  eyebrow: 'Settings',
  api: 'master-data/v1/payment-methods',
  route: '/setup/payment-methods',
  managePermission: P.SETTINGS_MANAGE,
  findInList: true,
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'kind', label: 'Kind', type: 'status' },
    { key: 'requiresReference', label: 'Needs reference', type: 'bool' },
    { key: 'sortOrder', label: 'Order', type: 'number' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: '[A-Z][A-Z0-9_]{1,19}',
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 60 },
    {
      key: 'kind',
      label: 'Kind',
      type: 'select',
      required: true,
      createOnly: true,
      options: ['CASH', 'CARD', 'UPI', 'CREDIT_NOTE', 'OTHER'].map((k) => ({ value: k, label: k })),
    },
    {
      key: 'requiresReference',
      label: 'Cashier must enter a reference (UTR, card slip)',
      type: 'checkbox',
    },
    {
      key: 'sortOrder',
      label: 'Order on the POS',
      type: 'number',
      required: true,
      min: 0,
      max: 999,
      defaultValue: 10,
    },
    { key: 'active', label: 'Active', type: 'checkbox', editOnly: true },
  ],
};

export const CATEGORIES: ResourceDef = {
  title: 'Categories',
  singular: 'category',
  eyebrow: 'Catalog',
  api: 'master-data/v1/categories',
  route: '/catalog/categories',
  managePermission: P.CATALOG_CATEGORY_MANAGE,
  activation: true,
  filters: [SEARCH, ACTIVE_FILTER],
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    {
      key: 'path',
      label: 'Under',
      value: (r) =>
        ((r['path'] as { name: string }[] | undefined) ?? [])
          .slice(0, -1)
          .map((p) => p.name)
          .join(' › '),
    },
    { key: 'defaultTrackingMode', label: 'Tracking', type: 'status' },
    { key: 'returnsAllowed', label: 'Returns', type: 'bool' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 120 },
    {
      key: 'parentId',
      label: 'Parent category',
      type: 'lookup',
      lookup: (l) => l.coded('master-data/v1/categories', { active: true }),
    },
    {
      key: 'defaultTrackingMode',
      label: 'Default tracking',
      type: 'select',
      required: true,
      options: TRACKING,
      defaultValue: 'NONE',
    },
    {
      key: 'returnsAllowed',
      label: 'Customer returns allowed',
      type: 'checkbox',
      defaultValue: true,
    },
  ],
};

export const BRANDS: ResourceDef = {
  title: 'Brands',
  singular: 'brand',
  eyebrow: 'Catalog',
  api: 'master-data/v1/brands',
  route: '/catalog/brands',
  managePermission: P.CATALOG_BRAND_MANAGE,
  activation: true,
  filters: [SEARCH, ACTIVE_FILTER],
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'ownLabel', label: 'Own label', type: 'bool' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 120 },
    { key: 'ownLabel', label: 'Our own label', type: 'checkbox' },
  ],
};

export const UOMS: ResourceDef = {
  title: 'Units of measure',
  singular: 'unit',
  eyebrow: 'Catalog',
  api: 'master-data/v1/uoms',
  route: '/catalog/uoms',
  managePermission: P.CATALOG_PRODUCT_MANAGE,
  readOnly: true,
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'decimalsAllowed', label: 'Decimals', type: 'number' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [],
};

export const PRODUCTS: ResourceDef = {
  title: 'Products',
  singular: 'product',
  eyebrow: 'Catalog',
  api: 'master-data/v1/products',
  route: '/catalog/products',
  managePermission: P.CATALOG_PRODUCT_MANAGE,
  activation: true,
  filters: [
    SEARCH,
    { key: 'itemType', label: 'Type', type: 'select', options: ITEM_TYPES },
    {
      key: 'categoryId',
      label: 'Category',
      type: 'lookup',
      lookup: (l) => l.coded('master-data/v1/categories'),
    },
    ACTIVE_FILTER,
  ],
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'itemType', label: 'Type', type: 'status' },
    { key: 'trackingMode', label: 'Tracking', type: 'status' },
    { key: 'stockUom', label: 'Unit' },
    {
      key: 'variants',
      label: 'Variants',
      type: 'number',
      value: (r) => (r['variants'] as unknown[] | undefined)?.length ?? 0,
    },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      createOnly: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 200 },
    {
      key: 'categoryId',
      label: 'Category',
      type: 'lookup',
      required: true,
      lookup: (l) => l.coded('master-data/v1/categories', { active: true }),
    },
    {
      key: 'brandId',
      label: 'Brand',
      type: 'lookup',
      lookup: (l) => l.coded('master-data/v1/brands', { active: true }),
    },
    { key: 'itemType', label: 'Item type', type: 'select', required: true, options: ITEM_TYPES },
    {
      key: 'trackingMode',
      label: 'Tracking',
      type: 'select',
      required: true,
      options: TRACKING,
      hint: 'Changes are refused once stock exists.',
    },
    { key: 'stockUom', label: 'Stock unit', type: 'select', required: true, optionsFrom: uoms },
    { key: 'salesUom', label: 'Sales unit', type: 'select', optionsFrom: uoms },
    { key: 'purchaseUom', label: 'Purchase unit', type: 'select', optionsFrom: uoms },
    { key: 'saleable', label: 'Sold at the POS', type: 'checkbox', defaultValue: true },
    { key: 'purchasable', label: 'Bought from vendors', type: 'checkbox', defaultValue: true },
    { key: 'manufactured', label: 'Made in our unit', type: 'checkbox' },
    {
      key: 'first.sku',
      label: 'First variant SKU',
      type: 'text',
      createOnly: true,
      required: true,
      uppercase: true,
      pattern: '[A-Z0-9][A-Z0-9.-]{0,39}',
      hint: 'More variants can be added after saving.',
    },
    {
      key: 'first.sizeCode',
      label: 'Size',
      type: 'text',
      createOnly: true,
      maxLength: 10,
      uppercase: true,
    },
    {
      key: 'first.colourCode',
      label: 'Colour',
      type: 'text',
      createOnly: true,
      maxLength: 20,
      uppercase: true,
    },
    { key: 'first.mrp', label: 'MRP', type: 'number', createOnly: true, min: 0 },
  ],
  toBody: (values, mode) => {
    if (mode === 'edit') {
      return values;
    }
    const { first, ...product } = values as { first: Record<string, unknown> } & Record<
      string,
      unknown
    >;
    return { ...product, variants: [{ ...first, attributes: {} }] };
  },
  panel: () => import('./product-variants/product-variants').then((m) => m.ProductVariants),
};

export const VENDORS: ResourceDef = {
  title: 'Vendors',
  singular: 'vendor',
  eyebrow: 'Partners',
  api: 'master-data/v1/vendors',
  route: '/partners/vendors',
  managePermission: P.VENDOR_MANAGE,
  activation: true,
  filters: [SEARCH, ACTIVE_FILTER],
  columns: [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'phone', label: 'Phone' },
    { key: 'gstin', label: 'GSTIN', type: 'mono' },
    { key: 'paymentTermsDays', label: 'Terms (days)', type: 'number' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    {
      key: 'code',
      label: 'Code',
      type: 'text',
      required: true,
      lockedOnEdit: true,
      uppercase: true,
      pattern: CODE,
      hint: CODE_HINT,
    },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 200 },
    { key: 'contactPerson', label: 'Contact person', type: 'text', maxLength: 120 },
    { key: 'phone', label: 'Phone', type: 'text', pattern: '[0-9+ -]{6,20}' },
    { key: 'email', label: 'Email', type: 'text', maxLength: 120 },
    { key: 'gstin', label: 'GSTIN', type: 'text', uppercase: true, pattern: '[0-9A-Za-z]{15}' },
    {
      key: 'pan',
      label: 'PAN',
      type: 'text',
      uppercase: true,
      pattern: '[A-Za-z]{5}[0-9]{4}[A-Za-z]',
    },
    {
      key: 'stateCode',
      label: 'State code',
      type: 'text',
      required: true,
      pattern: '[0-9]{2}',
      hint: STATE_HINT,
    },
    ...address,
    {
      key: 'paymentTermsDays',
      label: 'Payment terms (days)',
      type: 'number',
      required: true,
      min: 0,
      max: 365,
      defaultValue: 30,
    },
  ],
  toBody: (values, mode, record) =>
    mode === 'edit' ? { ...values, code: record?.['code'] } : values,
};

export const CUSTOMERS: ResourceDef = {
  title: 'Customers',
  singular: 'customer',
  eyebrow: 'Partners',
  api: 'inventory-sales/v1/customers',
  route: '/partners/customers',
  managePermission: P.CUSTOMER_MANAGE,
  filters: [{ key: 'q', label: 'Search', type: 'search' }],
  columns: [
    { key: 'name', label: 'Name' },
    { key: 'phone', label: 'Phone', type: 'mono' },
    { key: 'city', label: 'City' },
    { key: 'email', label: 'Email' },
    { key: 'active', label: 'Status', type: 'status' },
  ],
  fields: [
    { key: 'phone', label: 'Mobile number', type: 'text', required: true, pattern: '[0-9]{10,15}' },
    { key: 'name', label: 'Name', type: 'text', required: true, maxLength: 120 },
    { key: 'email', label: 'Email', type: 'text', maxLength: 120 },
    { key: 'city', label: 'City', type: 'text', maxLength: 80 },
    { key: 'notes', label: 'Notes', type: 'textarea', maxLength: 500 },
    { key: 'active', label: 'Active', type: 'checkbox', editOnly: true, defaultValue: true },
  ],
};
