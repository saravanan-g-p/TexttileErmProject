import { routes } from './app.routes';
import { PosWorkspace } from './workspace/pos-workspace';

describe('POS remote routes', () => {
  it('exposes relative routes the shell can mount under /pos', async () => {
    expect(routes.every((route) => !route.path?.startsWith('/'))).toBe(true);
    const root = routes.find((route) => route.path === '');
    expect(await root?.loadComponent?.()).toBe(PosWorkspace);
  });
});
