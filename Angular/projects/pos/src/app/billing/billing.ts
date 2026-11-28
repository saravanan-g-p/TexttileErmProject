import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  Api,
  Lookup,
  LookupOption,
  Lookups,
  MoneyPipe,
  Notify,
  QtyPipe,
  Session,
  newIdempotencyKey,
  round2,
  toNumber,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { Bill, POS, PaymentMethod, PosItem, SALES_API } from '../pos-api';
import { Receipt } from '../receipt/receipt';

interface CartLine {
  readonly key: number;
  readonly variantId: string;
  readonly sku: string;
  readonly name: string;
  readonly detail: string;
  readonly uom: string;
  readonly tracking: PosItem['variant']['trackingMode'];
  readonly stockUnitId: string | null;
  readonly label: string | null;
  readonly onHand: number;
  readonly mrp: number | null;
  readonly listPrice: number;
  quantity: number | null;
  unitPrice: number | null;
  discountPercent: number | null;
}

interface PaymentRow {
  methodCode: string;
  amount: number | null;
  reference: string;
}

let nextKey = 0;

/**
 * Walk-in billing: scan labels or barcodes, adjust quantities and discounts, take one or more payments,
 * finalise once (the idempotency key makes a double click or a retry safe), print the receipt.
 */
@Component({
  selector: 'pos-billing',
  imports: [FormsModule, Lookup, MoneyPipe, QtyPipe, Receipt],
  templateUrl: './billing.html',
  styleUrl: './billing.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:keydown.F9)': 'finalize()' },
})
export class Billing {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  protected readonly session = inject(Session);
  protected readonly customers = inject(Lookups).customers();
  private readonly scanInput = viewChild<ElementRef<HTMLInputElement>>('scan');

  protected readonly methods = signal<PaymentMethod[]>([]);
  protected readonly lines = signal<CartLine[]>([]);
  protected readonly payments = signal<PaymentRow[]>([]);
  protected readonly done = signal<Bill | null>(null);
  protected readonly busy = signal(false);
  protected readonly canOverride = computed(() => this.session.has(POS.DISCOUNT_OVERRIDE));
  protected code = '';
  protected customerId: string | null = null;
  protected overrideReason = '';
  protected newCustomer: { phone: string; name: string } | null = null;
  private idempotencyKey = newIdempotencyKey();

  constructor() {
    this.api.get<PaymentMethod[]>('master-data/v1/payment-methods').subscribe({
      next: (methods) => {
        const active = methods.filter((m) => m.active).sort((a, b) => a.sortOrder - b.sortOrder);
        this.methods.set(active);
        this.resetPayments();
      },
      error: (error: unknown) => this.notify.error(error),
    });
  }

  private resetPayments(): void {
    const cash = this.methods().find((m) => m.kind === 'CASH') ?? this.methods()[0];
    this.payments.set(cash ? [{ methodCode: cash.code, amount: null, reference: '' }] : []);
  }

  protected method(code: string): PaymentMethod | undefined {
    return this.methods().find((m) => m.code === code);
  }

  protected async scanned(): Promise<void> {
    const code = this.code.trim();
    const locationId = this.session.currentLocationId();
    if (!code || !locationId) {
      return;
    }
    this.code = '';
    try {
      const item = await firstValueFrom(
        this.api.get<PosItem>(`${SALES_API}/pos/items/${encodeURIComponent(code)}`, { locationId }),
      );
      this.addItem(item);
    } catch (error: unknown) {
      this.notify.error(error);
    }
    this.focusScan();
  }

  private addItem(item: PosItem): void {
    const v = item.variant;
    if (!v.saleable) {
      this.notify.error(new Error(`${v.sku} is not for sale.`));
      return;
    }
    if (item.price === null || item.price === undefined) {
      this.notify.error(
        new Error(`No selling price for ${v.sku} today. Set it under Catalog, Prices.`),
      );
      return;
    }
    if (v.trackingMode !== 'NONE' && !item.unit) {
      this.notify.error(
        new Error(`${v.sku} is sold by ${v.trackingMode.toLowerCase()}: scan the label on it.`),
      );
      return;
    }
    if (item.onHand <= 0) {
      this.notify.error(new Error(`${item.unit?.unit.label ?? v.sku} is not in stock here.`));
      return;
    }
    const unitId = item.unit?.unit.id ?? null;
    const existing = this.lines().find((l) => l.variantId === v.id && l.stockUnitId === unitId);
    if (existing) {
      if (v.trackingMode === 'NONE') {
        existing.quantity = (toNumber(existing.quantity) ?? 0) + 1;
        this.lines.update((lines) => [...lines]);
      } else {
        this.notify.error(new Error(`${existing.label} is already on the bill.`));
      }
      return;
    }
    const line: CartLine = {
      key: ++nextKey,
      variantId: v.id,
      sku: v.sku,
      name: v.productName,
      detail: [v.sizeCode, v.colourCode].filter(Boolean).join(' · '),
      uom: v.stockUom,
      tracking: v.trackingMode,
      stockUnitId: unitId,
      label: item.unit?.unit.label ?? null,
      onHand: item.onHand,
      mrp: v.mrp,
      listPrice: item.price,
      // A roll is cut to length: the cashier types the metres. A piece or a lot label sells what is left.
      quantity: v.trackingMode === 'ROLL' ? null : v.trackingMode === 'NONE' ? 1 : item.onHand,
      unitPrice: item.price,
      discountPercent: null,
    };
    this.lines.update((lines) => [...lines, line]);
    if (v.trackingMode === 'ROLL') {
      setTimeout(() => document.getElementById(`qty-${line.key}`)?.focus());
    }
  }

  private focusScan(): void {
    setTimeout(() => this.scanInput()?.nativeElement.focus());
  }

  protected remove(key: number): void {
    this.lines.update((lines) => lines.filter((l) => l.key !== key));
  }

  protected gross(line: CartLine): number {
    return round2((toNumber(line.quantity) ?? 0) * (toNumber(line.unitPrice) ?? 0));
  }

  protected discount(line: CartLine): number {
    return round2((this.gross(line) * (toNumber(line.discountPercent) ?? 0)) / 100);
  }

  protected net(line: CartLine): number {
    return round2(this.gross(line) - this.discount(line));
  }

  protected total(): number {
    return round2(this.lines().reduce((sum, l) => sum + this.net(l), 0));
  }

  protected totalDiscount(): number {
    return round2(this.lines().reduce((sum, l) => sum + this.discount(l), 0));
  }

  protected paid(): number {
    return round2(this.payments().reduce((sum, p) => sum + (toNumber(p.amount) ?? 0), 0));
  }

  protected due(): number {
    return round2(this.total() - this.paid());
  }

  /** A price change or a discount; the service decides whether it needs an override reason. */
  protected changed(): boolean {
    return this.lines().some(
      (l) => (toNumber(l.discountPercent) ?? 0) > 0 || toNumber(l.unitPrice) !== l.listPrice,
    );
  }

  protected addPayment(): void {
    const used = new Set(this.payments().map((p) => p.methodCode));
    const next = this.methods().find((m) => !used.has(m.code));
    if (next) {
      this.payments.update((rows) => [
        ...rows,
        { methodCode: next.code, amount: this.due() > 0 ? this.due() : null, reference: '' },
      ]);
    }
  }

  protected removePayment(index: number): void {
    this.payments.update((rows) => rows.filter((_, i) => i !== index));
  }

  protected payRest(row: PaymentRow): void {
    row.amount = round2((toNumber(row.amount) ?? 0) + Math.max(this.due(), 0));
    this.payments.update((rows) => [...rows]);
  }

  protected async addCustomer(): Promise<void> {
    const c = this.newCustomer;
    if (!c) {
      return;
    }
    try {
      const created = await firstValueFrom(
        this.api.post<{ id: string }>(`${SALES_API}/customers`, {
          phone: c.phone.trim(),
          name: c.name.trim(),
        }),
      );
      this.customerId = created.id;
      this.newCustomer = null;
      this.notify.success('Customer added.');
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  protected async finalize(): Promise<void> {
    if (this.busy() || this.done() || !this.lines().length) {
      return;
    }
    const missing = this.lines().find(
      (l) => !toNumber(l.quantity) || (toNumber(l.quantity) ?? 0) <= 0,
    );
    if (missing) {
      this.notify.error(new Error(`Enter the quantity of ${missing.label ?? missing.sku}.`));
      return;
    }
    const over = this.lines().find((l) => (toNumber(l.quantity) ?? 0) > l.onHand);
    if (over) {
      this.notify.error(
        new Error(`Only ${over.onHand} ${over.uom} of ${over.label ?? over.sku} is in stock here.`),
      );
      return;
    }
    const body = {
      locationId: this.session.currentLocationId(),
      customerId: this.customerId,
      overrideReason: this.overrideReason.trim() || null,
      lines: this.lines().map((l) => ({
        variantId: l.variantId,
        stockUnitId: l.stockUnitId,
        quantity: toNumber(l.quantity),
        unitPrice: toNumber(l.unitPrice) === l.listPrice ? null : toNumber(l.unitPrice),
        discountPercent: toNumber(l.discountPercent) || null,
        discountAmount: null,
      })),
      payments: this.payments()
        .filter((p) => (toNumber(p.amount) ?? 0) > 0)
        .map((p) => ({
          methodCode: p.methodCode,
          amount: toNumber(p.amount),
          reference: p.reference.trim() || null,
        })),
    };
    this.busy.set(true);
    try {
      const bill = await firstValueFrom(
        this.api.post<Bill>(`${SALES_API}/bills`, body, { idempotencyKey: this.idempotencyKey }),
      );
      this.done.set(bill);
      this.notify.success(`Bill ${bill.number} saved.`);
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  protected print(): void {
    window.print();
  }

  protected next(): void {
    this.done.set(null);
    this.lines.set([]);
    this.customerId = null;
    this.overrideReason = '';
    this.newCustomer = null;
    this.idempotencyKey = newIdempotencyKey();
    this.resetPayments();
    this.focusScan();
  }

  protected customerPicked(option: LookupOption | null): void {
    this.customerId = option?.id ?? null;
  }
}
