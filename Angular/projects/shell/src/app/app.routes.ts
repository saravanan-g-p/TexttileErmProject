import { inject } from '@angular/core';
import { Routes } from '@angular/router';
import { ChangePasswordPage, LoginPage, permissionGuard, signedInGuard } from '@erp/shared';
import { loadRemoteRoutes, REMOTE_MODULE_LOADER } from './core/federation/remote-routes';
import { ShellModule } from './core/federation/shell-modules';
import { P } from './core/permissions';
import { resourceRoutes } from './core/resource/resource-routes';
import {
  BRANDS,
  CATEGORIES,
  CUSTOMERS,
  LEGAL_ENTITIES,
  LOCATIONS,
  PAYMENT_METHODS,
  PRODUCTS,
  ROLES,
  TAX_REGISTRATIONS,
  UOMS,
  USERS,
  VENDORS,
} from './features/setup/setup.resources';
import { Layout } from './layout/layout';

export function buildRoutes(modules: readonly ShellModule[]): Routes {
  return [
    { path: 'login', title: 'Sign in · Textile ERP', component: LoginPage },
    {
      path: '',
      component: Layout,
      canActivate: [signedInGuard],
      canActivateChild: [signedInGuard],
      children: [
        {
          path: '',
          pathMatch: 'full',
          title: 'Dashboard · Textile ERP',
          loadComponent: () => import('./features/home/home').then((m) => m.Home),
        },
        {
          path: 'change-password',
          title: 'Change password · Textile ERP',
          component: ChangePasswordPage,
        },
        {
          path: 'forbidden',
          loadComponent: () => import('./features/forbidden/forbidden').then((m) => m.Forbidden),
        },
        ...resourceRoutes('setup/legal-entities', LEGAL_ENTITIES, P.ORG_LEGAL_ENTITY_MANAGE),
        ...resourceRoutes(
          'setup/tax-registrations',
          TAX_REGISTRATIONS,
          P.ORG_TAX_REGISTRATION_MANAGE,
        ),
        ...resourceRoutes('setup/locations', LOCATIONS, P.ORG_LOCATION_MANAGE),
        ...resourceRoutes('setup/users', USERS, P.ACCESS_USER_MANAGE),
        ...resourceRoutes('setup/roles', ROLES, P.ACCESS_ROLE_MANAGE),
        ...resourceRoutes('setup/payment-methods', PAYMENT_METHODS, P.SETTINGS_MANAGE),
        ...resourceRoutes('catalog/categories', CATEGORIES),
        ...resourceRoutes('catalog/brands', BRANDS),
        ...resourceRoutes('catalog/uoms', UOMS),
        ...resourceRoutes('catalog/products', PRODUCTS),
        ...resourceRoutes('partners/vendors', VENDORS),
        ...resourceRoutes('partners/customers', CUSTOMERS, P.CUSTOMER_MANAGE, P.POS_BILL_CREATE),
        {
          path: 'catalog/prices',
          title: 'Prices · Textile ERP',
          loadComponent: () => import('./features/setup/prices/prices').then((m) => m.Prices),
        },
        {
          path: 'purchasing',
          loadChildren: () =>
            import('./features/purchasing/purchasing.routes').then((m) => m.PURCHASING_ROUTES),
        },
        {
          path: 'inventory',
          loadChildren: () =>
            import('./features/inventory/inventory.routes').then((m) => m.INVENTORY_ROUTES),
        },
        {
          path: 'manufacturing',
          canActivate: [permissionGuard(P.MFG_ORDER_MANAGE, P.MFG_ORDER_COMPLETE)],
          loadChildren: () =>
            import('./features/manufacturing/manufacturing.routes').then(
              (m) => m.MANUFACTURING_ROUTES,
            ),
        },
        {
          path: 'finance',
          loadChildren: () =>
            import('./features/finance/finance.routes').then((m) => m.FINANCE_ROUTES),
        },
        {
          path: 'reports',
          loadChildren: () =>
            import('./features/reports/reports.routes').then((m) => m.REPORT_ROUTES),
        },
        ...modules.map((module) => ({
          path: module.path,
          title: `${module.label} · Textile ERP`,
          loadChildren: () => loadRemoteRoutes(module, inject(REMOTE_MODULE_LOADER)),
        })),
        {
          path: '**',
          title: 'Page not found · Textile ERP',
          loadComponent: () => import('./features/not-found/not-found').then((m) => m.NotFound),
        },
      ],
    },
  ];
}
