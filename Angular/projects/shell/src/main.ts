import { initFederation } from '@angular-architects/native-federation';
import { parseFederationManifest, parseRuntimeConfig } from './app/core/config/runtime-config';

/**
 * Startup order (Phase 2, Section 6.5): fetch the runtime config and the federation manifest, so the same
 * build artefact runs in every environment; initialise federation with that manifest; then bootstrap.
 */
async function start(): Promise<void> {
  const [config, manifest] = await Promise.all([
    fetchJson('config.json').then(parseRuntimeConfig),
    fetchJson('federation.manifest.json').then(parseFederationManifest),
  ]);
  const federation = await initFederation(manifest, {
    hostRemoteEntry: { url: './remoteEntry.json' },
  });
  const { bootstrap } = await import('./bootstrap');
  await bootstrap({ config, manifest, loadRemoteModule: federation.loadRemoteModule });
}

async function fetchJson(path: string): Promise<unknown> {
  const response = await fetch(path, { cache: 'no-store' });
  if (!response.ok) {
    throw new Error(`Could not load ${path}: HTTP ${response.status}`);
  }
  return response.json();
}

start().catch((error: unknown) => {
  console.error('Shell failed to start', error);
  const message = document.createElement('p');
  message.setAttribute('role', 'alert');
  message.textContent =
    'The application could not start. Check your connection and reload the page.';
  document.body.replaceChildren(message);
});
