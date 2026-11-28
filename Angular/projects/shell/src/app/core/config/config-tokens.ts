import { InjectionToken } from '@angular/core';
import { FederationManifest, RuntimeConfig } from './runtime-config';

export const RUNTIME_CONFIG = new InjectionToken<RuntimeConfig>('RUNTIME_CONFIG');
export const FEDERATION_MANIFEST = new InjectionToken<FederationManifest>('FEDERATION_MANIFEST');
