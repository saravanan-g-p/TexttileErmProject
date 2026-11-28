import { Routes } from '@angular/router';
import { permissionGuard } from '@erp/shared';
import { ResourceDef } from './resource';

/** List, new and edit routes for a resource. Separate routes for new and edit, so saving a new record opens a fresh form. */
export function resourceRoutes(path: string, def: ResourceDef, ...permissions: string[]): Routes {
  const canActivate = permissions.length ? [permissionGuard(...permissions)] : [];
  const list = () => import('./resource-list/resource-list').then((m) => m.ResourceList);
  const form = () => import('./resource-form/resource-form').then((m) => m.ResourceForm);
  return [
    { path, title: `${def.title} · Textile ERP`, loadComponent: list, data: { def }, canActivate },
    {
      path: `${path}/new`,
      title: `New ${def.singular} · Textile ERP`,
      loadComponent: form,
      data: { def },
      canActivate,
    },
    {
      path: `${path}/:id`,
      title: `${def.title} · Textile ERP`,
      loadComponent: form,
      data: { def },
      canActivate,
    },
  ];
}
