import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Api, Notify, Page, QtyPipe, toNumber } from '@erp/shared';
import { Subscription } from 'rxjs';

/** A stock unit (roll, piece or lot) on hand at a site, as the stock list returns it. */
interface UnitBalance {
  readonly stockUnitId: string;
  readonly label: string;
  readonly quantity: number;
  readonly stockUom: string;
}

export interface PickedUnit {
  readonly stockUnitId: string;
  readonly label: string;
  /** What is taken from the unit; less than {@link max} only when cutting is allowed. */
  readonly quantity: number;
  readonly max: number;
}

interface Row extends UnitBalance {
  picked: boolean;
  take: number | null;
}

/**
 * Lists the rolls, pieces or lots of one item on hand at a site and lets the user pick them, by ticking
 * or by scanning a label. With {@link allowCut} a roll can be cut: a smaller quantity is taken from it.
 */
@Component({
  selector: 'erp-unit-picker',
  imports: [FormsModule, QtyPipe],
  templateUrl: './unit-picker.html',
  styleUrl: './unit-picker.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UnitPicker {
  readonly locationId = input.required<string | null>();
  readonly variantId = input.required<string>();
  readonly allowCut = input(false);
  readonly selection = output<PickedUnit[]>();

  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly rows = signal<Row[]>([]);
  protected readonly loading = signal(false);
  protected scan = '';
  private request?: Subscription;

  constructor() {
    effect(() => this.load(this.locationId(), this.variantId()));
  }

  private load(locationId: string | null, variantId: string): void {
    this.request?.unsubscribe();
    this.rows.set([]);
    if (!locationId) {
      return;
    }
    this.loading.set(true);
    this.request = this.api
      .get<Page<UnitBalance>>('inventory-sales/v1/stock', { locationId, variantId, size: 200 })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (page) => {
          this.loading.set(false);
          this.rows.set(
            page.items
              .filter((u) => u.stockUnitId && u.quantity > 0)
              .map((u) => ({ ...u, picked: false, take: u.quantity })),
          );
          this.emit();
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.notify.error(error);
        },
      });
  }

  protected scanned(): void {
    const label = this.scan.trim();
    if (!label) {
      return;
    }
    const row = this.rows().find((r) => r.label === label);
    if (!row) {
      this.notify.error(new Error(`${label} is not on hand here for this item.`));
    } else {
      row.picked = true;
      this.emit();
    }
    this.scan = '';
  }

  protected emit(): void {
    this.selection.emit(
      this.rows()
        .filter((r) => r.picked)
        .map((r) => {
          const take = this.allowCut()
            ? Math.min(toNumber(r.take) ?? r.quantity, r.quantity)
            : r.quantity;
          return { stockUnitId: r.stockUnitId, label: r.label, quantity: take, max: r.quantity };
        }),
    );
  }

  protected total(): number {
    return this.rows()
      .filter((r) => r.picked)
      .reduce((sum, r) => sum + (this.allowCut() ? (toNumber(r.take) ?? 0) : r.quantity), 0);
  }
}
