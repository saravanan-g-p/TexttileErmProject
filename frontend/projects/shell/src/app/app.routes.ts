import { inject } from '@angular/core';
import { Routes } from '@angular/router';
import { loadRemoteRoutes, REMOTE_MODULE_LOADER } from './core/federation/remote-routes';
import { ShellModule } from './core/federation/shell-modules';

export function buildRoutes(modules: readonly ShellModule[]): Routes {
  return [
    {
      path: '',
      pathMatch: 'full',
      title: 'Home · Textile ERP',
      loadComponent: () => import('./features/home/home').then((m) => m.Home),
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
  ];
}
