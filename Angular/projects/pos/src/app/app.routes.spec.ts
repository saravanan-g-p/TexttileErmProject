import { routes } from './app.routes';
import { PosWorkspace } from './workspace/pos-workspace';

describe('POS remote routes', () => {
  it('exposes relative routes the shell can mount under /pos', async () => {
    const all = (list: typeof routes): typeof routes =>
      list.flatMap((r) => [r, ...all(r.children ?? [])]);
    expect(all(routes).every((route) => !route.path?.startsWith('/'))).toBe(true);
    const root = routes.find((route) => route.path === '');
    expect(await root?.loadComponent?.()).toBe(PosWorkspace);
  });

  it('has billing, bills, returns and the day close', () => {
    const children = routes[0].children?.map((r) => r.path);
    expect(children).toEqual(['', 'bill', 'bills', 'returns', 'day']);
  });
});
