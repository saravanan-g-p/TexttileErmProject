import { initFederation } from '@angular-architects/native-federation';

/** Standalone start of the POS remote for local development. Inside the shell, bootstrap.ts is not used. */
initFederation({}, { hostRemoteEntry: { url: './remoteEntry.json' } })
  .then(() => import('./bootstrap'))
  .catch((error: unknown) => console.error('POS remote failed to start', error));
