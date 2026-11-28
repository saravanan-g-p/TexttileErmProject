import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  Lookup,
  LookupOption,
  Lookups,
  MoneyPipe,
  QtyPipe,
  Session,
  StatusBadge,
  VariantRow,
  round2,
  toNumber,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { VariantInfo, VariantInfoService, parseUnits, unitHint } from '../../../core/variant-info';
import { PurchaseOrder } from '../po-editor/po-editor';

interface GrnUnit {
  readonly id: string;
  readonly seq: number;
  readonly quantity: number;
  readonly lotNumber: string | null;
  readonly accepted: boolean;
  readonly returned: boolean;
}

interface GrnLine {
  readonly id: string;
  readonly lineNo: number;
  readonly orderLineId: string | null;
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUom: string;
  readonly trackingMode: VariantInfo['trackingMode'];
  readonly receivedQuantity: number;
  readonly acceptedQuantity: number;
  readonly rejectedQuantity: number;
  readonly rejectionReason: string | null;
  readonly unitPrice: number;
  readonly landedUnitCost: number | null;
  readonly returnedQuantity: number;
  readonly invoicedQuantity: number;
  readonly units: GrnUnit[];
}

export interface Grn {
  readonly id: string;
  readonly number: string | null;
  readonly orderId: string | null;
  readonly orderNumber: string | null;
  readonly vendorId: string;
  readonly vendorName: string;
  readonly locationId: string;
  readonly locationCode: string;
  readonly vendorDocumentNo: string | null;
  readonly vendorDocumentDate: string | null;
  readonly receivedDate: string;
  readonly freight: number;
  readonly otherCharges: number;
  readonly status: string;
  readonly qcStatus: string;
  readonly remarks: string | null;
  readonly version: number;
  readonly lines: GrnLine[];
}

/** One line being received. Units are typed as text: roll lengths, a piece count or lot:quantity pairs. */
interface EditLine {
  orderLineId: string | null;
  variantId: string;
  label: string;
  tracking: VariantInfo['trackingMode'];
  uom: string;
  pending: number | null;
  quantity: number | null;
  unitPrice: number | null;
  units: string;
}

interface QcEntry {
  rejectedQuantity: number | null;
  reason: string;
  rejectedUnits: Set<string>;
}

const API = 'purchase/v1/grns';

/** Goods receipt: receive against an order (or direct), enter rolls, pieces or lots, record QC, post to stock. */
@Component({
  selector: 'erp-grn-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, QtyPipe, StatusBadge],
  templateUrl: './grn-editor.html',
  styleUrl: './grn-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class GrnEditor {
  protected readonly doc = inject(DocState<Grn>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);
  private readonly info = inject(VariantInfoService);
  private readonly route = inject(ActivatedRoute).snapshot;

  protected readonly id = this.route.paramMap.get('id');
  protected readonly vendors = this.lookups.vendors();
  protected readonly sites = this.lookups.sites();
  protected readonly variants = this.lookups.variants();
  protected readonly pickerKey = signal(0);

  protected readonly order = signal<PurchaseOrder | null>(null);
  protected head = {
    vendorId: null as string | null,
    locationId: this.session.currentLocationId(),
    vendorDocumentNo: '',
    vendorDocumentDate: '',
    receivedDate: today(),
    freight: null as number | null,
    otherCharges: null as number | null,
    remarks: '',
  };
  protected readonly lines = signal<EditLine[]>([]);
  protected qc = new Map<string, QcEntry>();

  protected readonly status = computed(() => this.doc.record()?.status ?? 'DRAFT');
  protected readonly canPost = computed(() => this.session.has(P.PURCHASE_GRN_POST));
  protected readonly canQc = computed(() => this.session.has(P.PURCHASE_QC_RECORD));
  protected readonly editable = computed(() => this.status() === 'DRAFT' && this.canPost());

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`).then((grn) => grn && this.fill(grn));
    } else {
      const orderId = this.route.queryParamMap.get('orderId');
      if (orderId) {
        void this.fromOrder(orderId);
      }
    }
  }

  private async fromOrder(orderId: string): Promise<void> {
    try {
      const order = await firstValueFrom(
        this.doc.api.get<PurchaseOrder>(`purchase/v1/purchase-orders/${orderId}`),
      );
      this.order.set(order);
      this.head.vendorId = order.vendorId;
      this.head.locationId = order.locationId;
      const open = order.lines.filter((l) => l.pendingQuantity > 0);
      const infos = await Promise.all(open.map((l) => firstValueFrom(this.info.get(l.variantId))));
      this.lines.set(
        open.map((l, i) => ({
          orderLineId: l.id,
          variantId: l.variantId,
          label: `${l.sku} · ${l.productName}`,
          tracking: infos[i].trackingMode,
          uom: l.stockUom,
          pending: l.pendingQuantity,
          quantity: infos[i].trackingMode === 'NONE' ? l.pendingQuantity : null,
          unitPrice: l.unitPrice,
          units: '',
        })),
      );
    } catch (error: unknown) {
      this.doc.notify.error(error);
    }
  }

  private fill(grn: Grn): void {
    this.head = {
      vendorId: grn.vendorId,
      locationId: grn.locationId,
      vendorDocumentNo: grn.vendorDocumentNo ?? '',
      vendorDocumentDate: grn.vendorDocumentDate ?? '',
      receivedDate: grn.receivedDate,
      freight: grn.freight || null,
      otherCharges: grn.otherCharges || null,
      remarks: grn.remarks ?? '',
    };
    this.lines.set(
      grn.lines.map((l) => ({
        orderLineId: l.orderLineId,
        variantId: l.variantId,
        label: `${l.sku} · ${l.productName}`,
        tracking: l.trackingMode,
        uom: l.stockUom,
        pending: null,
        quantity: l.trackingMode === 'NONE' ? l.receivedQuantity : null,
        unitPrice: l.unitPrice,
        units: unitsText(l),
      })),
    );
    this.qc = new Map(
      grn.lines.map((l) => [
        l.id,
        {
          rejectedQuantity: l.rejectedQuantity || null,
          reason: l.rejectionReason ?? '',
          rejectedUnits: new Set(l.units.filter((u) => !u.accepted).map((u) => u.id)),
        },
      ]),
    );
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
          orderLineId: null,
          variantId: option.id,
          label: option.label,
          tracking: info.trackingMode,
          uom: info.stockUom,
          pending: null,
          quantity: null,
          unitPrice: null,
          units: '',
        },
      ]);
    } catch (error: unknown) {
      this.doc.notify.error(error);
    }
  }

  protected remove(index: number): void {
    this.lines.update((lines) => lines.filter((_, i) => i !== index));
  }

  protected unitHint(line: EditLine): string {
    return unitHint(line.tracking, line.uom);
  }

  /** Quantity a line will receive, or null when the unit text is not valid yet. */
  protected received(line: EditLine): number | null {
    const units = parseUnits(line.tracking, line.units);
    if (line.tracking === 'NONE') {
      return toNumber(line.quantity);
    }
    return units ? round3(units.reduce((sum, u) => sum + u.quantity, 0)) : null;
  }

  protected value(): number {
    return round2(
      this.lines().reduce(
        (sum, l) => sum + (this.received(l) ?? 0) * (toNumber(l.unitPrice) ?? 0),
        0,
      ),
    );
  }

  protected async save(): Promise<void> {
    const lines = [];
    for (const l of this.lines()) {
      const units = parseUnits(l.tracking, l.units);
      if (units === null || (l.tracking !== 'NONE' && units.length === 0)) {
        this.doc.notify.error(new Error(`${l.label}: ${this.unitHint(l).toLowerCase()}.`));
        return;
      }
      lines.push({
        orderLineId: l.orderLineId,
        variantId: l.variantId,
        quantity: l.tracking === 'NONE' ? l.quantity : null,
        unitPrice: l.unitPrice,
        units,
      });
    }
    const body = {
      orderId: this.doc.record()?.orderId ?? this.order()?.id ?? null,
      vendorId: this.head.vendorId,
      locationId: this.head.locationId,
      vendorDocumentNo: this.head.vendorDocumentNo || null,
      vendorDocumentDate: this.head.vendorDocumentDate || null,
      receivedDate: this.head.receivedDate || null,
      freight: this.head.freight,
      otherCharges: this.head.otherCharges,
      remarks: this.head.remarks || null,
      lines,
    };
    if (!this.id) {
      const created = await this.doc.run(
        () => this.doc.api.post<Grn>(API, body),
        'Goods receipt saved. Record QC next.',
      );
      if (created) {
        void this.router.navigate(['/purchasing/grns', created.id], { replaceUrl: true });
      }
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.put<Grn>(`${API}/${this.id}`, body, this.doc.options()),
      'Goods receipt saved. Record QC again.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected entry(lineId: string): QcEntry {
    let e = this.qc.get(lineId);
    if (!e) {
      e = { rejectedQuantity: null, reason: '', rejectedUnits: new Set() };
      this.qc.set(lineId, e);
    }
    return e;
  }

  protected toggleUnit(lineId: string, unitId: string, rejected: boolean): void {
    const e = this.entry(lineId);
    if (rejected) {
      e.rejectedUnits.add(unitId);
    } else {
      e.rejectedUnits.delete(unitId);
    }
  }

  protected async recordQc(): Promise<void> {
    const grn = this.doc.record();
    if (!grn) {
      return;
    }
    type QcBody = {
      lineId: string;
      rejectedUnitIds: string[];
      rejectionReason: string | null;
      rejectedQuantity: number | null;
    };
    const lines = grn.lines
      .map((l: GrnLine): QcBody => {
        const e = this.entry(l.id);
        return l.units.length
          ? {
              lineId: l.id,
              rejectedUnitIds: [...e.rejectedUnits],
              rejectionReason: e.reason || null,
              rejectedQuantity: null,
            }
          : {
              lineId: l.id,
              rejectedQuantity: toNumber(e.rejectedQuantity) ?? 0,
              rejectionReason: e.reason || null,
              rejectedUnitIds: [],
            };
      })
      .filter((l: QcBody) => (l.rejectedQuantity ?? 0) > 0 || l.rejectedUnitIds.length > 0);
    const saved = await this.doc.run(
      () => this.doc.api.post<Grn>(`${API}/${grn.id}:record-qc`, { lines }, this.doc.options()),
      'QC recorded.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected async post(): Promise<void> {
    if (
      !(await this.doc.confirm(
        'Post to stock',
        'Accepted quantities go into stock at this site and the order is updated. This cannot be undone.',
      ))
    ) {
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.post<Grn>(`${API}/${this.id}:post`, null, this.doc.options()),
      'Goods receipt posted to stock.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected async cancel(): Promise<void> {
    if (!(await this.doc.confirm('Cancel receipt', 'The draft receipt is cancelled.'))) {
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.post<Grn>(`${API}/${this.id}:cancel`, null, this.doc.options()),
      'Goods receipt cancelled.',
    );
    if (saved) {
      this.fill(saved);
    }
  }
}

function round3(value: number): number {
  return Math.round(value * 1000) / 1000;
}

function unitsText(line: GrnLine): string {
  switch (line.trackingMode) {
    case 'ROLL':
      return line.units.map((u) => u.quantity).join(', ');
    case 'PIECE':
      return String(line.units.length);
    case 'LOT':
      return line.units.map((u) => `${u.lotNumber ?? ''}:${u.quantity}`).join(', ');
    default:
      return '';
  }
}
