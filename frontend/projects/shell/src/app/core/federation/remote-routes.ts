import { InjectionToken } from '@angular/core';
import { Routes } from '@angular/router';
import { RemoteUnavailable } from '../../features/remote-unavailable/remote-unavailable';
import { ShellModule } from './shell-modules';

/** The loader returned by initFederation; injected so routing can be tested without a network. */
export type RemoteModuleLoader = <T = unknown>(
  remoteName: string,
  exposedModule: string,
) => Promise<T>;

export const REMOTE_MODULE_LOADER = new InjectionToken<RemoteModuleLoader>('REMOTE_MODULE_LOADER');

/**
 * Loads a remote's exported `routes`. If the remote cannot be fetched or does not export routes, the
 * user gets an explanatory page with a retry, instead of a blank screen or a broken navigation.
 */
export async function loadRemoteRoutes(
  module: ShellModule,
  loader: RemoteModuleLoader,
): Promise<Routes> {
  try {
    const remote = await loader<{ routes?: unknown }>(module.remoteName, module.exposedModule);
    if (!Array.isArray(remote?.routes)) {
      throw new Error(
        `Remote "${module.remoteName}" does not export routes from ${module.exposedModule}`,
      );
    }
    return remote.routes as Routes;
  } catch (error: unknown) {
    console.error(`Could not load remote "${module.remoteName}"`, error);
    return [{ path: '**', component: RemoteUnavailable, data: { moduleLabel: module.label } }];
  }
}
