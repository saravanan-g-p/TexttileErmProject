import { Routes } from '@angular/router';

/**
 * Exposed to the shell as './routes' (federation.config.mjs) and used by the standalone POS app.
 * Paths are relative, so the shell can mount them under /pos.
 */
export const routes: Routes = [
  {
    path: '',
    title: 'Point of sale · Textile ERP',
    loadComponent: () => import('./workspace/pos-workspace').then((m) => m.PosWorkspace),
  },
];
