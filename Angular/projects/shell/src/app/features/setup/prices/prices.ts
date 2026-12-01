import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  Api,
  ErpDatePipe,
  Lookup,
  LookupSource,
  Lookups,
  MoneyPipe,
  Notify,
  Page,
  Session,
  VariantRow,
  today,
} from '@erp/shared';
import { Subject, debounceTime, firstValueFrom, switchMap, tap } from 'rxjs';
import { P } from '../../../core/permissions';

interface PriceRow extends VariantRow {
  readonly basePrice: number | null;
  readonly baseEffectiveFrom: string | null;
  readonly locationPrice: number | null;
  readonly locationEffectiveFrom: string | null;
}

/** Selling prices: a base price for all sites and an optional site price, each effective from a date. */
@Component({
  selector: 'erp-prices',
  imports: [Lookup, MoneyPipe, ErpDatePipe],
  templateUrl: './prices.html',
  styleUrl: './prices.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Prices {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  protected readonly canManage = inject(Session).has(P.CATALOG_PRICE_MANAGE);
  protected readonly sites: LookupSource = inject(Lookups).sites();
  protected readonly rows = signal<PriceRow[]>([]);
  protected readonly page = signal<Page<PriceRow> | null>(null);
  protected readonly loading = signal(true);
  protected locationId: string | null = null;
  private q = '';
  private readonly reload = new Subject<number>();

  constructor() {
    this.reload
      .pipe(
        debounceTime(150),
        tap(() => this.loading.set(true)),
        switchMap((page) =>
          this.api.get<Page<PriceRow>>('master-data/v1/prices', {
            q: this.q,
            locationId: this.locationId,
            page,
            size: 50,
          }),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe({
        next: (page) => {
          this.rows.set(page.items);
          this.page.set(page);
          this.loading.set(false);
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.notify.error(error);
        },
      });
    this.reload.next(0);
  }

  protected search(q: string): void {
    this.q = q;
    this.reload.next(0);
  }

  protected site(id: string | null): void {
    this.locationId = id;
    this.reload.next(0);
  }

  protected goTo(page: number): void {
    this.reload.next(page);
  }

  protected async set(row: PriceRow): Promise<void> {
    const scope = this.locationId ? 'this site only' : 'all sites (base price)';
    const text = await this.notify.confirm({
      title: `Price of ${row.sku}`,
      message: `Applies to ${scope} from today. MRP ${row.mrp ?? 'not set'}; the price cannot exceed it.`,
      input: 'Selling price in rupees',
      confirmLabel: 'Set price',
    });
    if (text === null) {
      return;
    }
    const price = Number(text);
    if (!Number.isFinite(price) || price <= 0) {
      this.notify.error(new Error('Enter a positive amount.'));
      return;
    }
    try {
      await firstValueFrom(
        this.api.post('master-data/v1/prices', {
          prices: [
            {
              variantId: row.variantId,
              locationId: this.locationId,
              price,
              effectiveFrom: today(),
            },
          ],
        }),
      );
      this.notify.success('Price saved.');
      this.reload.next(this.page()?.page ?? 0);
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }
}
