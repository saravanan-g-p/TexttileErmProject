import { Injectable, inject } from '@angular/core';
import { Api } from '@erp/shared';
import { Observable, map, shareReplay, switchMap } from 'rxjs';

export interface VariantInfo {
  readonly id: string;
  readonly sku: string;
  readonly productName: string;
  readonly trackingMode: 'NONE' | 'ROLL' | 'PIECE' | 'LOT';
  readonly stockUom: string;
  readonly mrp: number | null;
}

/** Variant details documents need before saving (tracking mode decides rolls, pieces or lots). Cached per session. */
@Injectable({ providedIn: 'root' })
export class VariantInfoService {
  private readonly api = inject(Api);
  private readonly cache = new Map<string, Observable<VariantInfo>>();

  get(variantId: string): Observable<VariantInfo> {
    let info = this.cache.get(variantId);
    if (!info) {
      info = this.api
        .get<{ id: string; productId: string; sku: string; mrp: number | null }>(
          `master-data/v1/variants/${variantId}`,
        )
        .pipe(
          switchMap((v) =>
            this.api
              .get<{ name: string; trackingMode: VariantInfo['trackingMode']; stockUom: string }>(
                `master-data/v1/products/${v.productId}`,
              )
              .pipe(
                map((p) => ({
                  id: v.id,
                  sku: v.sku,
                  productName: p.name,
                  trackingMode: p.trackingMode,
                  stockUom: p.stockUom,
                  mrp: v.mrp,
                })),
              ),
          ),
          shareReplay(1),
        );
      this.cache.set(variantId, info);
    }
    return info;
  }
}

/** Parses "42.5, 38, 40" into positive numbers; null when any entry is not a positive number. */
export function parseQuantities(text: string): number[] | null {
  const parts = text
    .split(/[\s,;]+/)
    .map((p) => p.trim())
    .filter(Boolean);
  const values = parts.map(Number);
  return values.length && values.every((v) => Number.isFinite(v) && v > 0) ? values : null;
}

export type TrackingMode = VariantInfo['trackingMode'];

export interface NewUnit {
  readonly quantity: number;
  readonly lotNumber: string | null;
}

/** What to type for new units of an item: roll lengths, a piece count, or lot:quantity pairs. */
export function unitHint(tracking: TrackingMode, uom: string): string {
  switch (tracking) {
    case 'ROLL':
      return `Length of each roll in ${uom}, separated by commas`;
    case 'PIECE':
      return 'Number of pieces (each gets its own label)';
    case 'LOT':
      return 'Lot and quantity, e.g. L101:50, L102:40';
    default:
      return '';
  }
}

/** New units from the typed text; [] for untracked items; null when the text does not parse. */
export function parseUnits(tracking: TrackingMode, text: string): NewUnit[] | null {
  const value = text.trim();
  switch (tracking) {
    case 'ROLL': {
      const lengths = parseQuantities(value);
      return lengths ? lengths.map((quantity) => ({ quantity, lotNumber: null })) : null;
    }
    case 'PIECE': {
      const count = Number(value);
      return Number.isInteger(count) && count > 0 && count <= 1000
        ? Array.from({ length: count }, () => ({ quantity: 1, lotNumber: null }))
        : null;
    }
    case 'LOT': {
      const units: NewUnit[] = [];
      for (const part of value
        .split(/[,;\n]+/)
        .map((p) => p.trim())
        .filter(Boolean)) {
        const [lot, qty] = part.split(':').map((s) => s.trim());
        const quantity = Number(qty);
        if (!lot || !Number.isFinite(quantity) || quantity <= 0) {
          return null;
        }
        units.push({ quantity, lotNumber: lot });
      }
      return units.length ? units : null;
    }
    default:
      return [];
  }
}
