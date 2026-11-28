/**
 * Business areas the shell can host. A module appears in navigation only when its remote is listed in
 * the federation manifest of the environment, so an area that is not deployed is never shown.
 *
 * Release 1 remotes are decided under Phase 2 decision A4 (5 remotes, or pos + backoffice from the
 * review). Only the POS remote exists in this build.
 */
export interface ShellModule {
  /** Remote name in federation.manifest.json. */
  readonly remoteName: string;
  /** Module the remote exposes in its federation.config.mjs. */
  readonly exposedModule: string;
  /** Route segment in the shell. */
  readonly path: string;
  readonly label: string;
  readonly description: string;
}

export const SHELL_MODULES: readonly ShellModule[] = [
  {
    remoteName: 'pos',
    exposedModule: './routes',
    path: 'pos',
    label: 'Point of sale',
    description: 'Walk-in billing, returns and cash sessions at the branch counter.',
  },
];

export function availableModules(
  manifest: Readonly<Record<string, string>>,
  modules: readonly ShellModule[] = SHELL_MODULES,
): ShellModule[] {
  return modules.filter((module) => Object.hasOwn(manifest, module.remoteName));
}
