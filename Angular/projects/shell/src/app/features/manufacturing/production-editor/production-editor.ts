import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDateTimePipe,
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
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { PickedUnit, UnitPicker } from '../../../core/unit-picker/unit-picker';

interface ComponentLine {
  readonly id: string;
  readonly variantId: string;
  readonly sku: string;
  readonly productName: string;
  readonly stockUom: string;
  readonly trackingMode: string;
  readonly plannedQuantity: number;
  readonly issuedQuantity: number;
  readonly issuedValue: number;
}

interface ProductionOrder {
  readonly id: string;
  readonly number: string;
  readonly locationId: string;
  readonly locationCode: string;
  readonly outputVariantId: string;
  readonly outputSku: string;
  readonly outputName: string;
  readonly plannedQuantity: number;
  readonly pieceRate: number;
  readonly status: string;
  readonly remarks: string | null;
  readonly completedQuantity: number | null;
  readonly materialCost: number | null;
  readonly labourCost: number | null;
  readonly unitCost: number | null;
  readonly completedAt: string | null;
  readonly createdAt: string;
  readonly version: number;
  readonly components: ComponentLine[];
  readonly outputLabels: string[];
}

interface DraftComponent {
  variantId: string;
  label: string;
  quantity: number | null;
}

interface Issue {
  quantity: number | null;
  picked: PickedUnit[];
}

const API = 'inventory-sales/v1/production-orders';

/** Production order: plan the output and materials, release, issue fabric and trims, complete with material plus piece-rate cost. */
@Component({
  selector: 'erp-production-editor',
  imports: [
    FormsModule,
    RouterLink,
    Lookup,
    MoneyPipe,
    QtyPipe,
    ErpDateTimePipe,
    StatusBadge,
    UnitPicker,
  ],
  templateUrl: './production-editor.html',
  styleUrl: './production-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class ProductionEditor {
  protected readonly doc = inject(DocState<ProductionOrder>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);

  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  protected readonly sites = this.lookups.sites();
  protected readonly variants = this.lookups.variants();
  protected readonly pickerKey = signal(0);
  protected readonly components = signal<DraftComponent[]>([]);
  protected head = {
    locationId: this.session.currentLocationId(),
    outputVariantId: null as string | null,
    plannedQuantity: null as number | null,
    pieceRate: null as number | null,
    remarks: '',
  };
  protected issues = new Map<string, Issue>();
  protected issueKey = signal(0);

  protected readonly status = computed(() => this.doc.record()?.status ?? 'DRAFT');
  protected readonly canManage = computed(() => this.session.has(P.MFG_ORDER_MANAGE));
  protected readonly canComplete = computed(() => this.session.has(P.MFG_ORDER_COMPLETE));
  protected readonly issuing = computed(
    () => ['RELEASED', 'IN_PROGRESS'].includes(this.status()) && this.canManage(),
  );

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`).then((o) => o && this.resetIssues(o));
    }
  }

  private resetIssues(order: ProductionOrder): void {
    this.issues = new Map(order.components.map((c) => [c.id, { quantity: null, picked: [] }]));
    this.issueKey.update((k) => k + 1);
  }

  /** Issue entry for a component; created on first use because the record renders before load() resolves. */
  protected issue(id: string): Issue {
    let entry = this.issues.get(id);
    if (!entry) {
      entry = { quantity: null, picked: [] };
      this.issues.set(id, entry);
    }
    return entry;
  }

  protected add(option: LookupOption<VariantRow> | null): void {
    if (option && !this.components().some((c) => c.variantId === option.id)) {
      this.components.update((list) => [
        ...list,
        { variantId: option.id, label: option.label, quantity: null },
      ]);
    }
    setTimeout(() => this.pickerKey.update((k) => k + 1));
  }

  protected remove(index: number): void {
    this.components.update((list) => list.filter((_, i) => i !== index));
  }

  protected async save(): Promise<void> {
    const body = {
      ...this.head,
      remarks: this.head.remarks || null,
      components: this.components().map((c) => ({ variantId: c.variantId, quantity: c.quantity })),
    };
    const created = await this.doc.run(
      () => this.doc.api.post<ProductionOrder>(API, body),
      'Production order created.',
    );
    if (created) {
      void this.router.navigate(['/manufacturing/orders', created.id], { replaceUrl: true });
    }
  }

  protected async release(): Promise<void> {
    await this.doc.run(
      () =>
        this.doc.api.post<ProductionOrder>(`${API}/${this.id}:release`, null, this.doc.options()),
      'Released to the floor.',
    );
  }

  protected async cancel(): Promise<void> {
    if (await this.doc.confirm('Cancel order')) {
      await this.doc.run(
        () =>
          this.doc.api.post<ProductionOrder>(`${API}/${this.id}:cancel`, null, this.doc.options()),
        'Order cancelled.',
      );
    }
  }

  protected async issueMaterials(): Promise<void> {
    const order: ProductionOrder = this.doc.record()!;
    const lines: { componentId: string; stockUnitId: string | null; quantity: number }[] = [];
    for (const c of order.components) {
      const i = this.issue(c.id);
      if (c.trackingMode === 'NONE') {
        const q = toNumber(i.quantity);
        if (q && q > 0) {
          lines.push({ componentId: c.id, stockUnitId: null, quantity: q });
        }
      } else {
        i.picked.forEach((u) =>
          lines.push({ componentId: c.id, stockUnitId: u.stockUnitId, quantity: u.quantity }),
        );
      }
    }
    if (!lines.length) {
      this.doc.notify.error(new Error('Enter or pick the materials to issue.'));
      return;
    }
    const saved = await this.doc.run(
      () =>
        this.doc.api.post<ProductionOrder>(
          `${API}/${order.id}:issue`,
          { lines },
          this.doc.options(),
        ),
      'Materials issued.',
    );
    if (saved) {
      this.resetIssues(saved);
    }
  }

  protected async complete(): Promise<void> {
    const order = this.doc.record()!;
    const text = await this.doc.notify.confirm({
      title: 'Complete order',
      message: `How many ${order.outputSku} were made? Their cost is the material issued plus the piece rate.`,
      input: 'Quantity made',
      confirmLabel: 'Complete',
    });
    const quantity = toNumber(text);
    if (text === null) {
      return;
    }
    if (!quantity || quantity <= 0) {
      this.doc.notify.error(new Error('Enter the quantity made.'));
      return;
    }
    await this.doc.run(
      () =>
        this.doc.api.post<ProductionOrder>(
          `${API}/${order.id}:complete`,
          { quantity },
          this.doc.options(),
        ),
      'Completed; finished goods are in stock.',
    );
  }
}
