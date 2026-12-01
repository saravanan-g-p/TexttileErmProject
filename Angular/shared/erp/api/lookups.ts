import { Injectable, inject } from '@angular/core';
import { Observable, map, of, catchError } from 'rxjs';
import { LookupOption, LookupSource } from '../ui/lookup/lookup';
import { Api, Page } from './api';

export interface LocationRow {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly locationType: string;
  readonly stockHolding: boolean;
  readonly active: boolean;
  readonly subLocations?: LocationRow[];
}

export interface VariantRow {
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly sizeCode: string | null;
  readonly colourCode: string | null;
  readonly mrp: number | null;
  readonly effectivePrice: number | null;
}

export interface VendorRow {
  readonly id: string;
  readonly code: string;
  readonly name: string;
  readonly paymentTermsDays: number;
  readonly active: boolean;
}

/** Site types that hold stock and documents (sub-locations such as QUARANTINE are not chosen by users). */
export const SITE_TYPES = ['HEAD_OFFICE', 'WAREHOUSE', 'BRANCH', 'MANUFACTURING'];

/** The searchable sources used by lookups across the app. */
@Injectable({ providedIn: 'root' })
export class Lookups {
  private readonly api = inject(Api);

  /** Active sites, optionally of one type. */
  sites(type?: string): LookupSource<LocationRow> {
    return {
      search: (q) =>
        this.api
          .get<Page<LocationRow>>('master-data/v1/locations', { q, type, active: true, size: 50 })
          .pipe(
            map((page) =>
              page.items.filter((l) => SITE_TYPES.includes(l.locationType)).map(locationOption),
            ),
          ),
      resolve: (id) =>
        this.api.get<LocationRow>(`master-data/v1/locations/${id}`).pipe(
          map(locationOption),
          catchError(() => of(null)),
        ),
    };
  }

  vendors(): LookupSource<VendorRow> {
    return {
      search: (q) =>
        this.api
          .get<Page<VendorRow>>('master-data/v1/vendors', { q, active: true, size: 30 })
          .pipe(
            map((page) =>
              page.items.map((v) => ({ id: v.id, label: `${v.code} · ${v.name}`, data: v })),
            ),
          ),
      resolve: (id) =>
        this.api.get<VendorRow>(`master-data/v1/vendors/${id}`).pipe(
          map((v) => ({ id: v.id, label: `${v.code} · ${v.name}`, data: v })),
          catchError(() => of(null)),
        ),
    };
  }

  /** Variants with product name and current price, from the price list. */
  variants(locationId?: string | null): LookupSource<VariantRow> {
    return {
      search: (q) =>
        this.api
          .get<Page<VariantRow>>('master-data/v1/prices', { q, locationId, size: 30 })
          .pipe(map((page) => page.items.map(variantOption))),
      resolve: (id) =>
        this.api
          .get<{ id: string; sku: string; sizeCode: string | null; colourCode: string | null }>(
            `master-data/v1/variants/${id}`,
          )
          .pipe(
            map((v) => ({
              id: v.id,
              label: v.sku,
              sub: [v.sizeCode, v.colourCode].filter(Boolean).join(' · '),
            })),
            catchError(() => of(null)),
          ),
    };
  }

  customers(): LookupSource<{ id: string; phone: string; name: string }> {
    return {
      search: (q) =>
        this.api
          .get<Page<{ id: string; phone: string; name: string }>>('inventory-sales/v1/customers', {
            q,
            size: 20,
          })
          .pipe(
            map((page) =>
              page.items.map((c) => ({ id: c.id, label: `${c.name} · ${c.phone}`, data: c })),
            ),
          ),
      resolve: (id) =>
        this.api
          .get<{ id: string; phone: string; name: string }>(`inventory-sales/v1/customers/${id}`)
          .pipe(
            map((c) => ({ id: c.id, label: `${c.name} · ${c.phone}`, data: c })),
            catchError(() => of(null)),
          ),
    };
  }

  /** Any list endpoint of {id, code, name} rows, paged or not. */
  coded(path: string, extra?: Record<string, string | boolean>): LookupSource {
    return {
      search: (q) =>
        this.api.get<Page<CodedRow> | CodedRow[]>(path, { q, size: 50, ...extra }).pipe(
          map((result) => (Array.isArray(result) ? result : result.items)),
          map((rows) =>
            rows
              .filter((r) => !q || `${r.code} ${r.name}`.toLowerCase().includes(q.toLowerCase()))
              .map(codedOption),
          ),
        ),
      resolve: (id) =>
        this.api.get<CodedRow>(`${path}/${id}`).pipe(
          map(codedOption),
          catchError(() => of(null)),
        ),
    };
  }

  /** A fixed list, searched in the browser. */
  static fixed(options: readonly LookupOption[]): LookupSource {
    return {
      search: (q) =>
        of(options.filter((o) => !q || o.label.toLowerCase().includes(q.toLowerCase()))),
      resolve: (id) => of(options.find((o) => o.id === id) ?? null),
    };
  }
}

interface CodedRow {
  readonly id: string;
  readonly code?: string;
  readonly name?: string;
  readonly legalName?: string;
  readonly gstin?: string;
}

function codedOption(row: CodedRow): LookupOption {
  const name = row.name ?? row.legalName ?? row.gstin ?? '';
  return { id: row.id, label: row.code ? `${row.code} · ${name}` : name, data: row };
}

function locationOption(l: LocationRow): LookupOption<LocationRow> {
  return {
    id: l.id,
    label: `${l.code} · ${l.name}`,
    sub: l.locationType.replace(/_/g, ' ').toLowerCase(),
    data: l,
  };
}

function variantOption(v: VariantRow): LookupOption<VariantRow> {
  const detail = [v.sizeCode, v.colourCode].filter(Boolean).join(' · ');
  return {
    id: v.variantId,
    label: `${v.sku} · ${v.productName}`,
    sub: detail || undefined,
    data: v,
  };
}

export type { Observable };
