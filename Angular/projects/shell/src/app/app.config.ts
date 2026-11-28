import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { buildRoutes } from './app.routes';
import { FEDERATION_MANIFEST, RUNTIME_CONFIG } from './core/config/config-tokens';
import { FederationManifest, RuntimeConfig } from './core/config/runtime-config';
import { REMOTE_MODULE_LOADER, RemoteModuleLoader } from './core/federation/remote-routes';
import { availableModules } from './core/federation/shell-modules';
import { correlationIdInterceptor } from './core/http/correlation-id.interceptor';
import { authInterceptor } from '@erp/shared';

export interface ShellStartup {
  readonly config: RuntimeConfig;
  readonly manifest: FederationManifest;
  readonly loadRemoteModule: RemoteModuleLoader;
}

export function createAppConfig(startup: ShellStartup): ApplicationConfig {
  return {
    providers: [
      provideBrowserGlobalErrorListeners(),
      { provide: RUNTIME_CONFIG, useValue: startup.config },
      { provide: FEDERATION_MANIFEST, useValue: startup.manifest },
      { provide: REMOTE_MODULE_LOADER, useValue: startup.loadRemoteModule },
      provideRouter(buildRoutes(availableModules(startup.manifest)), withComponentInputBinding()),
      provideHttpClient(withFetch(), withInterceptors([correlationIdInterceptor, authInterceptor])),
    ],
  };
}
