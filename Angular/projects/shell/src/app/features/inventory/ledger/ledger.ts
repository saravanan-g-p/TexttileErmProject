import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { Api, Column, DataTable, Lookup, Lookups, Notify, Page, addDays, today } from '@erp/shared';
import { Subject, debounceTime, switchMap, tap } from 'rxjs';

interface LedgerRow {
  readonly id: string;
  readonly postedAt: string;
  readonly businessDate: string;
  readonly movementType: string;
  readonly quantity: number;
  readonly unitCost: number;
  readonly value: number;
  readonly balanceAfter: number;
  readonly sourceType: string;
  readonly sourceNumber: string | null;
  readonly reasonCode: string | null;
}

/** Stock movements: every receipt, sale, transfer, adjustment and production posting, with the running balance. */
@Component({
  selector: 'erp-ledger',
  imports: [FormsModule, DataTable, Lookup],
  templateUrl: './ledger.html',
  styleUrl: './ledger.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Ledger {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  protected readonly sites = inject(Lookups).sites();
  protected readonly variants = inject(Lookups).variants();
  protected readonly rows = signal<LedgerRow[]>([]);
  protected readonly page = signal<Page<LedgerRow> | null>(null);
  protected readonly loading = signal(false);
  protected filters = {
    variantId: this.query.get('variantId'),
    locationId: this.query.get('locationId'),
    stockUnitId: this.query.get('stockUnitId'),
    from: addDays(today(), -90),
    to: today(),
  };
  private readonly reload = new Subject<number>();

  protected readonly columns: Column<LedgerRow>[] = [
    { key: 'postedAt', label: 'Posted', type: 'datetime' },
    { key: 'businessDate', label: 'Business date', type: 'date' },
    { key: 'movementType', label: 'Movement', type: 'status' },
    { key: 'sourceNumber', label: 'Document', type: 'mono' },
    { key: 'reasonCode', label: 'Reason' },
    { key: 'quantity', label: 'Quantity', type: 'qty' },
    { key: 'unitCost', label: 'Unit cost', type: 'money' },
    { key: 'value', label: 'Value', type: 'money' },
    { key: 'balanceAfter', label: 'Balance', type: 'qty' },
  ];

  constructor() {
    this.reload
      .pipe(
        debounceTime(150),
        tap(() => this.loading.set(true)),
        switchMap((page) =>
          this.api.get<Page<LedgerRow>>('inventory-sales/v1/stock/ledger', {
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

  protected variantPicked(id: string | null): void {
    this.filters.variantId = id;
    this.filters.stockUnitId = null;
    this.refresh();
  }

  protected refresh(page = 0): void {
    this.reload.next(page);
  }
}
