import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api, Column, DataTable, Lookup, Lookups, Notify, Page, Session } from '@erp/shared';
import { Subject, debounceTime, switchMap, tap } from 'rxjs';

interface BalanceRow {
  readonly locationId: string;
  readonly locationCode: string;
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUnitId: string | null;
  readonly label: string | null;
  readonly quantity: number;
  readonly stockUom: string;
  readonly unitCost: number;
  readonly value: number;
}

/** Stock on hand by site, item and roll / piece / lot, with value at moving average cost. */
@Component({
  selector: 'erp-stock',
  imports: [FormsModule, DataTable, Lookup],
  templateUrl: './stock.html',
  styleUrl: './stock.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Stock {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly router = inject(Router);
  protected readonly sites = inject(Lookups).sites();
  protected readonly rows = signal<BalanceRow[]>([]);
  protected readonly page = signal<Page<BalanceRow> | null>(null);
  protected readonly loading = signal(true);
  protected filters = {
    locationId: inject(Session).currentLocationId(),
    q: '',
    includeZero: false,
  };
  private readonly reload = new Subject<number>();

  protected readonly columns: Column<BalanceRow>[] = [
    { key: 'locationCode', label: 'Site', type: 'mono' },
    { key: 'sku', label: 'SKU', type: 'mono' },
    { key: 'productName', label: 'Product' },
    { key: 'label', label: 'Roll / piece / lot', type: 'mono' },
    { key: 'quantity', label: 'On hand', type: 'qty' },
    { key: 'stockUom', label: 'Unit' },
    { key: 'unitCost', label: 'Unit cost', type: 'money' },
    { key: 'value', label: 'Value', type: 'money' },
  ];

  constructor() {
    this.reload
      .pipe(
        debounceTime(200),
        tap(() => this.loading.set(true)),
        switchMap((page) =>
          this.api.get<Page<BalanceRow>>('inventory-sales/v1/stock', {
            ...this.filters,
            page,
            size: 50,
          }),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe({
        next: (page) => {
          this.loading.set(false);
          this.rows.set(page.items);
          this.page.set(page);
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.notify.error(error);
        },
      });
    this.refresh();
  }

  protected refresh(page = 0): void {
    this.reload.next(page);
  }

  protected open(row: BalanceRow): void {
    void this.router.navigate(['/inventory/ledger'], {
      queryParams: {
        variantId: row.variantId,
        locationId: row.locationId,
        stockUnitId: row.stockUnitId ?? undefined,
      },
    });
  }
}
