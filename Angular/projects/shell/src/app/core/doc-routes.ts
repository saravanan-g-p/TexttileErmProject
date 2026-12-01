import { Type } from '@angular/core';
import { Routes } from '@angular/router';
import { permissionGuard } from '@erp/shared';
import { ResourceDef } from './resource/resource';

/**
 * List, new and open routes for a business document: the generic list, and the document's own editor
 * for new and existing records. The editor reads the id from the route ("new" when absent).
 */
export function docRoutes(
  path: string,
  def: ResourceDef,
  editor: () => Promise<Type<unknown>>,
  ...permissions: string[]
): Routes {
  const canActivate = permissions.length ? [permissionGuard(...permissions)] : [];
  const list = () => import('./resource/resource-list/resource-list').then((m) => m.ResourceList);
  return [
    { path, title: `${def.title} · Textile ERP`, loadComponent: list, data: { def }, canActivate },
    {
      path: `${path}/new`,
      title: `New ${def.singular} · Textile ERP`,
      loadComponent: editor,
      data: { def },
      canActivate,
    },
    {
      path: `${path}/:id`,
      title: `${def.title} · Textile ERP`,
      loadComponent: editor,
      data: { def },
      canActivate,
    },
  ];
}
