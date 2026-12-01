import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  Lookup,
  LookupOption,
  Lookups,
  MoneyPipe,
  QtyPipe,
  ErpDatePipe,
  Session,
  StatusBadge,
  VariantRow,
  round2,
  toNumber,
  today,
} from '@erp/shared';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';

interface OrderLine {
  readonly id: string;
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUom: string;
  readonly quantity: number;
  readonly unitPrice: number;
  readonly amount: number;
  readonly receivedQuantity: number;
  readonly pendingQuantity: number;
}

export interface PurchaseOrder {
  readonly id: string;
  readonly number: string | null;
  readonly vendorId: string;
  readonly vendorName: string;
  readonly locationId: string;
  readonly locationCode: string;
  readonly orderDate: string;
  readonly expectedDate: string | null;
  readonly status: string;
  readonly remarks: string | null;
  readonly totalValue: number;
  readonly closedReason: string | null;
  readonly version: number;
  readonly lines: OrderLine[];
}

interface EditLine {
  variantId: string;
  label: string;
  quantity: number | null;
  unitPrice: number | null;
}

const API = 'purchase/v1/purchase-orders';

/** Purchase order: draft lines, then submit, approve, receive against it, close or cancel. */
@Component({
  selector: 'erp-po-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, QtyPipe, ErpDatePipe, StatusBadge],
  templateUrl: './po-editor.html',
  styleUrl: './po-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class PoEditor {
  protected readonly doc = inject(DocState<PurchaseOrder>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);

  protected readonly vendors = this.lookups.vendors();
  protected readonly sites = this.lookups.sites();
  protected readonly variants = this.lookups.variants();
  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');

  protected head = {
    vendorId: null as string | null,
    locationId: this.session.currentLocationId(),
    orderDate: today(),
    expectedDate: '',
    remarks: '',
  };
  protected readonly lines = signal<EditLine[]>([]);
  protected readonly pickerKey = signal(0);

  protected readonly status = computed(() => this.doc.record()?.status ?? 'DRAFT');
  protected readonly editable = computed(
    () => this.status() === 'DRAFT' && this.session.has(P.PURCHASE_ORDER_MANAGE),
  );
  protected readonly canApprove = computed(() => this.session.has(P.PURCHASE_ORDER_APPROVE));
  protected readonly canManage = computed(() => this.session.has(P.PURCHASE_ORDER_MANAGE));
  protected readonly canReceive = computed(() => this.session.has(P.PURCHASE_GRN_POST));

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`).then((order) => order && this.fill(order));
    }
  }

  private fill(order: PurchaseOrder): void {
    this.head = {
      vendorId: order.vendorId,
      locationId: order.locationId,
      orderDate: order.orderDate,
      expectedDate: order.expectedDate ?? '',
      remarks: order.remarks ?? '',
    };
    this.lines.set(
      order.lines.map((l) => ({
        variantId: l.variantId,
        label: `${l.sku} · ${l.productName}`,
        quantity: l.quantity,
        unitPrice: l.unitPrice,
      })),
    );
  }

  protected add(option: LookupOption<VariantRow> | null): void {
    if (!option) {
      return;
    }
    if (!this.lines().some((l) => l.variantId === option.id)) {
      this.lines.update((lines) => [
        ...lines,
        { variantId: option.id, label: option.label, quantity: null, unitPrice: null },
      ]);
    }
    setTimeout(() => this.pickerKey.update((k) => k + 1));
  }

  protected remove(index: number): void {
    this.lines.update((lines) => lines.filter((_, i) => i !== index));
  }

  protected amount(line: EditLine): number {
    return round2((toNumber(line.quantity) ?? 0) * (toNumber(line.unitPrice) ?? 0));
  }

  protected total(): number {
    return round2(this.lines().reduce((sum, l) => sum + this.amount(l), 0));
  }

  protected async save(): Promise<void> {
    const body = {
      vendorId: this.head.vendorId,
      locationId: this.head.locationId,
      orderDate: this.head.orderDate || null,
      expectedDate: this.head.expectedDate || null,
      remarks: this.head.remarks || null,
      lines: this.lines().map((l) => ({
        variantId: l.variantId,
        quantity: l.quantity,
        unitPrice: l.unitPrice,
      })),
    };
    if (!this.id) {
      const created = await this.doc.run(
        () => this.doc.api.post<PurchaseOrder>(API, body),
        'Purchase order saved as draft.',
      );
      if (created) {
        void this.router.navigate(['/purchasing/orders', created.id], { replaceUrl: true });
      }
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.put<PurchaseOrder>(`${API}/${this.id}`, body, this.doc.options()),
      'Purchase order saved.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected async act(action: 'submit' | 'approve' | 'reopen', message: string): Promise<void> {
    const order = await this.doc.run(
      () =>
        this.doc.api.post<PurchaseOrder>(`${API}/${this.id}:${action}`, null, this.doc.options()),
      message,
    );
    if (order) {
      this.fill(order);
    }
  }

  protected async withReason(
    action: 'cancel' | 'close',
    title: string,
    message: string,
  ): Promise<void> {
    const reason = await this.doc.reason(title);
    if (reason === null) {
      return;
    }
    const order = await this.doc.run(
      () =>
        this.doc.api.post<PurchaseOrder>(
          `${API}/${this.id}:${action}`,
          { reason },
          this.doc.options(),
        ),
      message,
    );
    if (order) {
      this.fill(order);
    }
  }
}
