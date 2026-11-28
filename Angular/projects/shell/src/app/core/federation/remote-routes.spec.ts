import { Routes } from '@angular/router';
import { RemoteUnavailable } from '../../features/remote-unavailable/remote-unavailable';
import { loadRemoteRoutes, RemoteModuleLoader } from './remote-routes';
import { availableModules, ShellModule } from './shell-modules';

const pos: ShellModule = {
  remoteName: 'pos',
  exposedModule: './routes',
  path: 'pos',
  label: 'Point of sale',
  description: 'Counter billing',
};

describe('loadRemoteRoutes', () => {
  beforeEach(() => vi.spyOn(console, 'error').mockImplementation(() => undefined));
  afterEach(() => vi.restoreAllMocks());

  it('returns the routes the remote exports', async () => {
    const routes: Routes = [{ path: '', children: [] }];
    const loader = vi.fn(async () => ({ routes })) as unknown as RemoteModuleLoader;

    await expect(loadRemoteRoutes(pos, loader)).resolves.toBe(routes);
    expect(loader).toHaveBeenCalledWith('pos', './routes');
  });

  it('falls back to the unavailable page when the remote cannot be fetched', async () => {
    const loader = (async () => {
      throw new TypeError('Failed to fetch');
    }) as RemoteModuleLoader;

    const routes = await loadRemoteRoutes(pos, loader);

    expect(routes).toEqual([
      { path: '**', component: RemoteUnavailable, data: { moduleLabel: 'Point of sale' } },
    ]);
  });

  it('falls back when the remote exposes something other than routes', async () => {
    const loader = (async () => ({ App: class {} })) as unknown as RemoteModuleLoader;

    const routes = await loadRemoteRoutes(pos, loader);

    expect(routes[0]?.component).toBe(RemoteUnavailable);
  });
});

describe('availableModules', () => {
  it('lists only modules whose remote is deployed in this environment', () => {
    expect(availableModules({ pos: '/remotes/pos/remoteEntry.json' }, [pos])).toEqual([pos]);
    expect(availableModules({}, [pos])).toEqual([]);
  });
});
