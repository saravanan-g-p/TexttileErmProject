import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDateTimePipe,
  Lookup,
  LookupOption,
  Lookups,
  QtyPipe,
  Session,
  StatusBadge,
  VariantRow,
  toNumber,
} from '@erp/shared';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { PickedUnit, UnitPicker } from '../../../core/unit-picker/unit-picker';

interface TransferUnit {
  readonly stockUnitId: string;
  readonly label: string;
  readonly cutFromUnitId: string | null;
  readonly quantity: number;
  readonly receivedQuantity: number | null;
}

interface TransferLine {
  readonly id: string;
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUom: string;
  readonly trackingMode: string;
  readonly requestedQuantity: number;
  readonly dispatchedQuantity: number;
  readonly receivedQuantity: number;
  readonly shortageQuantity: number;
  readonly units: TransferUnit[];
}

interface Transfer {
  readonly id: string;
  readonly number: string;
  readonly fromLocationId: string;
  readonly fromCode: string;
  readonly toLocationId: string;
  readonly toCode: string;
  readonly status: string;
  readonly remarks: string | null;
  readonly requestedAt: string;
  readonly dispatchedAt: string | null;
  readonly receivedAt: string | null;
  readonly version: number;
  readonly lines: TransferLine[];
}

interface DraftLine {
  variantId: string;
  label: string;
  quantity: number | null;
}

/** Work for one line while dispatching or receiving. */
interface Work {
  quantity: number | null;
  picked: PickedUnit[];
  received: Map<string, number | null>;
}

const API = 'inventory-sales/v1/transfers';

/** Branch transfer: request, dispatch (rolls can be cut), receive at the other site with shortages recorded. */
@Component({
  selector: 'erp-transfer-editor',
  imports: [FormsModule, RouterLink, Lookup, QtyPipe, ErpDateTimePipe, StatusBadge, UnitPicker],
  templateUrl: './transfer-editor.html',
  styleUrl: './transfer-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class TransferEditor {
  protected readonly doc = inject(DocState<Transfer>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);

  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  protected readonly sites = this.lookups.sites();
  protected readonly variants = this.lookups.variants();
  protected readonly pickerKey = signal(0);
  protected readonly lines = signal<DraftLine[]>([]);
  protected head = {
    fromLocationId: this.session.currentLocationId(),
    toLocationId: null as string | null,
    remarks: '',
  };
  protected work = new Map<string, Work>();

  protected readonly canDispatch = computed(
    () => this.doc.record()?.status === 'REQUESTED' && this.session.has(P.TRANSFER_DISPATCH),
  );
  protected readonly canReceive = computed(
    () => this.doc.record()?.status === 'DISPATCHED' && this.session.has(P.TRANSFER_RECEIVE),
  );
  protected readonly canCancel = computed(
    () => this.doc.record()?.status === 'REQUESTED' && this.session.has(P.TRANSFER_MANAGE),
  );

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`).then((t) => t && this.prepare(t));
    }
  }

  private prepare(t: Transfer): void {
    this.work = new Map(
      t.lines.map((l) => [
        l.id,
        {
          quantity: t.status === 'REQUESTED' ? l.requestedQuantity : l.dispatchedQuantity,
          picked: [],
          received: new Map(l.units.map((u) => [u.stockUnitId, u.quantity])),
        },
      ]),
    );
  }

  /** Work for a line; prepared on first use because the record renders before load() resolves. */
  protected w(lineId: string): Work {
    if (!this.work.has(lineId)) {
      const t = this.doc.record();
      if (t) {
        this.prepare(t);
      }
    }
    return this.work.get(lineId) ?? { quantity: 0, picked: [], received: new Map() };
  }

  protected add(option: LookupOption<VariantRow> | null): void {
    if (option && !this.lines().some((l) => l.variantId === option.id)) {
      this.lines.update((lines) => [
        ...lines,
        { variantId: option.id, label: option.label, quantity: null },
      ]);
    }
    setTimeout(() => this.pickerKey.update((k) => k + 1));
  }

  protected remove(index: number): void {
    this.lines.update((lines) => lines.filter((_, i) => i !== index));
  }

  protected async save(): Promise<void> {
    const body = {
      ...this.head,
      remarks: this.head.remarks || null,
      lines: this.lines().map((l) => ({ variantId: l.variantId, quantity: l.quantity })),
    };
    const created = await this.doc.run(
      () => this.doc.api.post<Transfer>(API, body),
      'Transfer requested.',
    );
    if (created) {
      void this.router.navigate(['/inventory/transfers', created.id], { replaceUrl: true });
    }
  }

  protected setReceived(lineId: string, unitId: string, value: number | null): void {
    this.w(lineId).received.set(unitId, value);
  }

  protected async dispatch(): Promise<void> {
    const t: Transfer = this.doc.record()!;
    const lines = t.lines
      .map((l) => {
        const w = this.w(l.id);
        return l.trackingMode === 'NONE'
          ? {
              lineId: l.id,
              quantity: toNumber(w.quantity) ?? 0,
              units: [] as { stockUnitId: string; quantity: number }[],
            }
          : {
              lineId: l.id,
              quantity: null,
              units: w.picked.map((u) => ({ stockUnitId: u.stockUnitId, quantity: u.quantity })),
            };
      })
      .filter((l) => (l.quantity ?? 0) > 0 || l.units.length > 0);
    if (!lines.length) {
      this.doc.notify.error(new Error('Enter what you are sending.'));
      return;
    }
    if (
      await this.doc.confirm(
        'Dispatch',
        `Stock leaves ${t.fromCode} and is in transit to ${t.toCode}.`,
      )
    ) {
      const saved = await this.doc.run(
        () => this.doc.api.post<Transfer>(`${API}/${t.id}:dispatch`, { lines }, this.doc.options()),
        'Dispatched.',
      );
      if (saved) {
        this.prepare(saved);
      }
    }
  }

  protected async receive(): Promise<void> {
    const t: Transfer = this.doc.record()!;
    const lines = t.lines
      .filter((l) => l.dispatchedQuantity > 0)
      .map((l) => {
        const w = this.w(l.id);
        return l.units.length
          ? {
              lineId: l.id,
              receivedQuantity: null,
              units: l.units.map((u) => ({
                stockUnitId: u.stockUnitId,
                receivedQuantity: toNumber(w.received.get(u.stockUnitId)) ?? 0,
              })),
            }
          : { lineId: l.id, receivedQuantity: toNumber(w.quantity) ?? 0, units: [] };
      });
    if (
      await this.doc.confirm(
        'Receive',
        `Stock goes into ${t.toCode}. Anything not received is recorded as a shortage.`,
      )
    ) {
      const saved = await this.doc.run(
        () => this.doc.api.post<Transfer>(`${API}/${t.id}:receive`, { lines }, this.doc.options()),
        'Received.',
      );
      if (saved) {
        this.prepare(saved);
      }
    }
  }

  protected async cancel(): Promise<void> {
    if (await this.doc.confirm('Cancel transfer')) {
      await this.doc.run(
        () => this.doc.api.post<Transfer>(`${API}/${this.id}:cancel`, null, this.doc.options()),
        'Transfer cancelled.',
      );
    }
  }
}
