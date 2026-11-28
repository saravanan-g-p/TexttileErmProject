import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, ErpDateTimePipe, HumanizePipe, MoneyPipe, Notify, Page, QtyPipe } from '@erp/shared';
import { firstValueFrom } from 'rxjs';

interface ScanResult {
  readonly kind: 'STOCK_UNIT' | 'VARIANT';
  readonly variant: {
    readonly id: string;
    readonly sku: string;
    readonly productName: string;
    readonly sizeCode: string | null;
    readonly colourCode: string | null;
    readonly mrp: number | null;
    readonly trackingMode: string;
    readonly stockUom: string;
  };
  readonly unit: {
    readonly unit: {
      readonly id: string;
      readonly label: string;
      readonly unitType: string;
      readonly lotNumber: string | null;
      readonly initialQuantity: number;
      readonly unitCost: number;
      readonly sourceType: string;
      readonly createdAt: string;
      readonly parentUnitId: string | null;
    };
    readonly onHand: { locationId: string; locationCode: string; quantity: number }[];
  } | null;
}

interface Place {
  readonly locationId: string;
  readonly locationCode: string;
  readonly quantity: number;
}

/** Scan a roll / piece label or an item barcode to see what it is and where the stock is. */
@Component({
  selector: 'erp-scan',
  imports: [FormsModule, RouterLink, MoneyPipe, QtyPipe, ErpDateTimePipe, HumanizePipe],
  templateUrl: './scan.html',
  styleUrl: './scan.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Scan {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('code');
  protected code = '';
  protected readonly result = signal<ScanResult | null>(null);
  protected readonly places = signal<Place[]>([]);
  protected readonly busy = signal(false);

  protected async lookup(): Promise<void> {
    const code = this.code.trim();
    if (!code || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.result.set(null);
    this.places.set([]);
    try {
      const result = await firstValueFrom(
        this.api.get<ScanResult>(`inventory-sales/v1/scan/${encodeURIComponent(code)}`),
      );
      this.result.set(result);
      if (result.unit) {
        this.places.set(result.unit.onHand.filter((p) => p.quantity > 0));
      } else {
        const page = await firstValueFrom(
          this.api.get<Page<Place>>('inventory-sales/v1/stock', {
            variantId: result.variant.id,
            size: 200,
          }),
        );
        const bySite = new Map<string, Place>();
        for (const row of page.items) {
          const prev = bySite.get(row.locationId);
          bySite.set(row.locationId, { ...row, quantity: (prev?.quantity ?? 0) + row.quantity });
        }
        this.places.set([...bySite.values()]);
      }
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
      this.code = '';
      this.input().nativeElement.focus();
    }
  }
}
