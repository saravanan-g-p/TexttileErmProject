import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDateTimePipe,
  HumanizePipe,
  Lookup,
  LookupOption,
  Lookups,
  MoneyPipe,
  QtyPipe,
  Session,
  StatusBadge,
  VariantRow,
  toNumber,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { PickedUnit, UnitPicker } from '../../../core/unit-picker/unit-picker';
import { TrackingMode, VariantInfoService, parseUnits, unitHint } from '../../../core/variant-info';
import { ADJUSTMENT_REASONS } from '../inventory.resources';

interface AdjustmentLine {
  readonly id: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUom: string;
  readonly label: string | null;
  readonly quantity: number;
  readonly unitCost: number | null;
  readonly lotNumber: string | null;
}

interface Adjustment {
  readonly id: string;
  readonly number: string;
  readonly locationId: string;
  readonly locationCode: string;
  readonly reasonCode: string;
  readonly remarks: string | null;
  readonly status: string;
  readonly requestedBy: string;
  readonly requestedAt: string;
  readonly decidedAt: string | null;
  readonly version: number;
  readonly lines: AdjustmentLine[];
}

interface EditLine {
  readonly key: number;
  readonly variantId: string;
  readonly label: string;
  readonly tracking: TrackingMode;
  readonly uom: string;
  direction: 'ADD' | 'REMOVE';
  quantity: number | null;
  unitCost: number | null;
  units: string;
  picked: PickedUnit[];
}

const API = 'inventory-sales/v1/stock-adjustments';
let nextKey = 0;

/** Stock adjustment: opening stock, count differences, damage. Another user approves it before stock changes. */
@Component({
  selector: 'erp-adjustment-editor',
  imports: [
    FormsModule,
    RouterLink,
    Lookup,
    MoneyPipe,
    QtyPipe,
    ErpDateTimePipe,
    HumanizePipe,
    StatusBadge,
    UnitPicker,
  ],
  templateUrl: './adjustment-editor.html',
  styleUrl: './adjustment-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class AdjustmentEditor {
  protected readonly doc = inject(DocState<Adjustment>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);
  private readonly info = inject(VariantInfoService);

  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  protected readonly reasons = ADJUSTMENT_REASONS;
  protected readonly sites = this.lookups.sites();
  protected readonly variants = this.lookups.variants();
  protected readonly pickerKey = signal(0);
  protected readonly lines = signal<EditLine[]>([]);
  protected head = {
    locationId: this.session.currentLocationId(),
    reasonCode: 'COUNT_DIFFERENCE',
    remarks: '',
  };

  protected readonly canApprove = computed(() => {
    const a = this.doc.record();
    return (
      !!a &&
      a.status === 'PENDING' &&
      this.session.has(P.INVENTORY_ADJUST_APPROVE) &&
      a.requestedBy !== this.session.user()?.id
    );
  });
  protected readonly canCreate = computed(() => this.session.has(P.INVENTORY_ADJUST));

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`);
    }
  }

  protected hint(line: EditLine): string {
    return unitHint(line.tracking, line.uom);
  }

  protected async add(option: LookupOption<VariantRow> | null): Promise<void> {
    if (!option) {
      return;
    }
    setTimeout(() => this.pickerKey.update((k) => k + 1));
    try {
      const info = await firstValueFrom(this.info.get(option.id));
      this.lines.update((lines) => [
        ...lines,
        {
          key: ++nextKey,
          variantId: option.id,
          label: option.label,
          tracking: info.trackingMode,
          uom: info.stockUom,
          direction: 'ADD',
          quantity: null,
          unitCost: null,
          units: '',
          picked: [],
        },
      ]);
    } catch (error: unknown) {
      this.doc.notify.error(error);
    }
  }

  protected remove(key: number): void {
    this.lines.update((lines) => lines.filter((l) => l.key !== key));
  }

  protected reasonChanged(): void {
    if (this.head.reasonCode === 'OPENING_STOCK') {
      this.lines().forEach((l) => (l.direction = 'ADD'));
    }
  }

  protected async save(): Promise<void> {
    const body: {
      variantId: string;
      stockUnitId: string | null;
      quantity: number;
      unitCost: number | null;
      lotNumber: string | null;
    }[] = [];
    for (const l of this.lines()) {
      const cost = toNumber(l.unitCost);
      if (l.tracking === 'NONE') {
        const q = toNumber(l.quantity);
        if (!q || q <= 0) {
          this.doc.notify.error(new Error(`${l.label}: enter the quantity.`));
          return;
        }
        body.push({
          variantId: l.variantId,
          stockUnitId: null,
          quantity: l.direction === 'ADD' ? q : -q,
          unitCost: l.direction === 'ADD' ? cost : null,
          lotNumber: null,
        });
      } else if (l.direction === 'ADD') {
        const units = parseUnits(l.tracking, l.units);
        if (!units?.length) {
          this.doc.notify.error(new Error(`${l.label}: ${this.hint(l).toLowerCase()}.`));
          return;
        }
        units.forEach((u) =>
          body.push({
            variantId: l.variantId,
            stockUnitId: null,
            quantity: u.quantity,
            unitCost: cost,
            lotNumber: u.lotNumber,
          }),
        );
      } else {
        if (!l.picked.length) {
          this.doc.notify.error(new Error(`${l.label}: pick the rolls, pieces or lots to reduce.`));
          return;
        }
        l.picked.forEach((u) =>
          body.push({
            variantId: l.variantId,
            stockUnitId: u.stockUnitId,
            quantity: -u.quantity,
            unitCost: null,
            lotNumber: null,
          }),
        );
      }
    }
    const created = await this.doc.run(
      () =>
        this.doc.api.post<Adjustment>(API, {
          ...this.head,
          remarks: this.head.remarks || null,
          lines: body,
        }),
      'Adjustment sent for approval.',
    );
    if (created) {
      void this.router.navigate(['/inventory/adjustments', created.id], { replaceUrl: true });
    }
  }

  protected async approve(): Promise<void> {
    if (
      await this.doc.confirm(
        'Approve adjustment',
        'Stock changes as listed. This cannot be undone.',
      )
    ) {
      await this.doc.run(
        () => this.doc.api.post<Adjustment>(`${API}/${this.id}:approve`, null, this.doc.options()),
        'Adjustment approved; stock updated.',
      );
    }
  }

  protected async reject(): Promise<void> {
    const remarks = await this.doc.reason('Reject adjustment', 'Remarks');
    if (remarks !== null) {
      await this.doc.run(
        () =>
          this.doc.api.post<Adjustment>(
            `${API}/${this.id}:reject`,
            { remarks },
            this.doc.options(),
          ),
        'Adjustment rejected.',
      );
    }
  }
}
