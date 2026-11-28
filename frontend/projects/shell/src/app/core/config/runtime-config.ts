// This file must not import Angular or any shared package: main.ts uses it before Native Federation has
// set up the import map, and a shared import here would fail to resolve at startup.

/**
 * Environment-specific settings fetched at startup from config.json. Nothing environment-specific is
 * compiled into the bundle, so one artefact is promoted from test to production.
 */
export interface RuntimeConfig {
  /** Base path of the API gateway. Same origin as the shell, so no CORS (Phase 2, Section 6.5). */
  readonly apiBaseUrl: string;
  /** Shown in the top bar so staff can tell test from production at a glance. */
  readonly environmentName: string;
}

/** Remote name to remoteEntry.json URL, as consumed by Native Federation. */
export type FederationManifest = Readonly<Record<string, string>>;

export class ConfigError extends Error {
  override readonly name = 'ConfigError';
}

const REMOTE_NAME = /^[a-z][a-z0-9-]*$/;

export function parseRuntimeConfig(raw: unknown): RuntimeConfig {
  const value = asRecord(raw, 'config.json');
  const apiBaseUrl = requireString(value, 'apiBaseUrl', 'config.json');
  if (!apiBaseUrl.startsWith('/') || apiBaseUrl.startsWith('//')) {
    throw new ConfigError('config.json: apiBaseUrl must be a same-origin path such as "/api"');
  }
  return {
    apiBaseUrl: apiBaseUrl.replace(/\/+$/, ''),
    environmentName: requireString(value, 'environmentName', 'config.json'),
  };
}

export function parseFederationManifest(raw: unknown): FederationManifest {
  const value = asRecord(raw, 'federation.manifest.json');
  const manifest: Record<string, string> = {};
  for (const [name, url] of Object.entries(value)) {
    if (!REMOTE_NAME.test(name)) {
      throw new ConfigError(`federation.manifest.json: invalid remote name "${name}"`);
    }
    if (typeof url !== 'string' || !url.endsWith('remoteEntry.json')) {
      throw new ConfigError(`federation.manifest.json: "${name}" must point at a remoteEntry.json`);
    }
    manifest[name] = url;
  }
  return Object.freeze(manifest);
}

function asRecord(raw: unknown, source: string): Record<string, unknown> {
  if (typeof raw !== 'object' || raw === null || Array.isArray(raw)) {
    throw new ConfigError(`${source}: expected a JSON object`);
  }
  return raw as Record<string, unknown>;
}

function requireString(value: Record<string, unknown>, key: string, source: string): string {
  const field = value[key];
  if (typeof field !== 'string' || field.trim() === '') {
    throw new ConfigError(`${source}: "${key}" is required`);
  }
  return field.trim();
}
