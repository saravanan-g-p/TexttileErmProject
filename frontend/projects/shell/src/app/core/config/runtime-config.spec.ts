import { ConfigError, parseFederationManifest, parseRuntimeConfig } from './runtime-config';

describe('parseRuntimeConfig', () => {
  it('accepts a same-origin API path and trims a trailing slash', () => {
    expect(parseRuntimeConfig({ apiBaseUrl: '/api/', environmentName: 'Local' })).toEqual({
      apiBaseUrl: '/api',
      environmentName: 'Local',
    });
  });

  it.each([
    [{ environmentName: 'Local' }, 'apiBaseUrl'],
    [{ apiBaseUrl: '/api' }, 'environmentName'],
    [{ apiBaseUrl: 'https://elsewhere.example/api', environmentName: 'Local' }, 'same-origin'],
    [{ apiBaseUrl: '//elsewhere.example/api', environmentName: 'Local' }, 'same-origin'],
    [[], 'JSON object'],
    [null, 'JSON object'],
  ])('rejects %j', (raw, message) => {
    expect(() => parseRuntimeConfig(raw)).toThrow(ConfigError);
    expect(() => parseRuntimeConfig(raw)).toThrow(message);
  });
});

describe('parseFederationManifest', () => {
  it('accepts remote entries', () => {
    expect(parseFederationManifest({ pos: '/remotes/pos/remoteEntry.json' })).toEqual({
      pos: '/remotes/pos/remoteEntry.json',
    });
  });

  it('rejects entries that do not point at a remoteEntry.json', () => {
    expect(() => parseFederationManifest({ pos: '/remotes/pos/main.js' })).toThrow(ConfigError);
  });

  it('rejects unsafe remote names', () => {
    expect(() => parseFederationManifest({ 'Pos App': '/remotes/pos/remoteEntry.json' })).toThrow(
      ConfigError,
    );
  });
});
