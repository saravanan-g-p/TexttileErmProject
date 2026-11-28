import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDatePipe,
  Lookup,
  Lookups,
  MoneyPipe,
  QtyPipe,
  Session,
  StatusBadge,
  round2,
  toNumber,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';

interface InvoiceLine {
  readonly id: string;
  readonly grnLineId: string;
  readonly grnNumber: string;
  readonly sku: string;
  readonly quantity: number;
  readonly unitPrice: number;
  readonly amount: number;
  readonly orderPrice: number | null;
  readonly grnPrice: number;
  readonly matchResult: string;
}

export interface Invoice {
  readonly id: string;
  readonly number: string | null;
  readonly vendorId: string;
  readonly vendorName: string;
  readonly locationId: string;
  readonly vendorInvoiceNo: string;
  readonly invoiceDate: string;
  readonly dueDate: string | null;
  readonly taxableAmount: number;
  readonly taxAmount: number;
  readonly otherCharges: number;
  readonly total: number;
  readonly status: string;
  readonly matchStatus: string;
  readonly matchNotes: string | null;
  readonly overrideReason: string | null;
  readonly version: number;
  readonly lines: InvoiceLine[];
}

interface Billable {
  readonly grnLineId: string;
  readonly grnId: string;
  readonly grnNumber: string;
  readonly receivedDate: string;
  readonly sku: string;
  readonly productName: string;
  readonly openQuantity: number;
  readonly unitPrice: number;
}

interface EditLine extends Billable {
  include: boolean;
  quantity: number | null;
  price: number | null;
}

const API = 'purchase/v1/invoices';

/** Vendor invoice: bill posted receipts, three-way match against GRN and order prices, post (with an override reason on a price mismatch). */
@Component({
  selector: 'erp-invoice-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, QtyPipe, ErpDatePipe, StatusBadge],
  templateUrl: './invoice-editor.html',
  styleUrl: './invoice-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class InvoiceEditor {
  protected readonly doc = inject(DocState<Invoice>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);
  private readonly route = inject(ActivatedRoute).snapshot;

  protected readonly id = this.route.paramMap.get('id');
  protected readonly vendors = this.lookups.vendors();
  protected readonly sites = this.lookups.sites();

  protected head = {
    vendorId: this.route.queryParamMap.get('vendorId'),
    locationId: this.session.currentLocationId(),
    vendorInvoiceNo: '',
    invoiceDate: today(),
    taxAmount: null as number | null,
    otherCharges: null as number | null,
  };
  protected readonly lines = signal<EditLine[]>([]);
  protected readonly loadingLines = signal(false);

  protected readonly editable = computed(
    () =>
      (this.doc.record()?.status ?? 'DRAFT') === 'DRAFT' &&
      this.session.has(P.PURCHASE_INVOICE_MANAGE),
  );
  protected readonly canOverride = computed(() => this.session.has(P.PURCHASE_ORDER_APPROVE));

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`).then((invoice) => invoice && this.fill(invoice));
    } else if (this.head.vendorId) {
      void this.loadBillable(this.head.vendorId, null);
    }
  }

  private fill(invoice: Invoice): void {
    this.head = {
      vendorId: invoice.vendorId,
      locationId: invoice.locationId,
      vendorInvoiceNo: invoice.vendorInvoiceNo,
      invoiceDate: invoice.invoiceDate,
      taxAmount: invoice.taxAmount || null,
      otherCharges: invoice.otherCharges || null,
    };
    if (invoice.status === 'DRAFT') {
      void this.loadBillable(invoice.vendorId, invoice);
    }
  }

  protected vendorPicked(vendorId: string | null): void {
    this.head.vendorId = vendorId;
    this.lines.set([]);
    if (vendorId) {
      void this.loadBillable(vendorId, null);
    }
  }

  private async loadBillable(vendorId: string, invoice: Invoice | null): Promise<void> {
    this.loadingLines.set(true);
    try {
      const rows = await firstValueFrom(
        this.doc.api.get<Billable[]>(`${API}/billable`, { vendorId }),
      );
      const onInvoice = new Map((invoice?.lines ?? []).map((l) => [l.grnLineId, l]));
      this.lines.set(
        rows.map((r) => {
          const existing = onInvoice.get(r.grnLineId);
          return {
            ...r,
            include: invoice ? !!existing : true,
            quantity: existing?.quantity ?? r.openQuantity,
            price: existing?.unitPrice ?? r.unitPrice,
          };
        }),
      );
    } catch (error: unknown) {
      this.doc.notify.error(error);
    } finally {
      this.loadingLines.set(false);
    }
  }

  protected amount(line: EditLine): number {
    return line.include ? round2((toNumber(line.quantity) ?? 0) * (toNumber(line.price) ?? 0)) : 0;
  }

  protected taxable(): number {
    return round2(this.lines().reduce((sum, l) => sum + this.amount(l), 0));
  }

  protected total(): number {
    return round2(
      this.taxable() +
        (toNumber(this.head.taxAmount) ?? 0) +
        (toNumber(this.head.otherCharges) ?? 0),
    );
  }

  protected async save(): Promise<void> {
    const body = {
      vendorId: this.head.vendorId,
      locationId: this.head.locationId,
      vendorInvoiceNo: this.head.vendorInvoiceNo,
      invoiceDate: this.head.invoiceDate,
      taxAmount: this.head.taxAmount,
      otherCharges: this.head.otherCharges,
      lines: this.lines()
        .filter((l) => l.include)
        .map((l) => ({ grnLineId: l.grnLineId, quantity: l.quantity, unitPrice: l.price })),
    };
    if (!this.id) {
      const created = await this.doc.run(
        () => this.doc.api.post<Invoice>(API, body),
        'Invoice saved and matched.',
      );
      if (created) {
        void this.router.navigate(['/purchasing/invoices', created.id], { replaceUrl: true });
      }
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.put<Invoice>(`${API}/${this.id}`, body, this.doc.options()),
      'Invoice saved and matched again.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected async post(): Promise<void> {
    const invoice = this.doc.record();
    if (!invoice) {
      return;
    }
    let overrideReason: string | null = null;
    if (invoice.matchStatus !== 'MATCHED') {
      overrideReason = await this.doc.notify.confirm({
        title: 'Post with price difference',
        message: `${invoice.matchNotes ?? 'The invoice does not match.'} Explain why it should be paid as billed.`,
        input: 'Override reason',
        confirmLabel: 'Post invoice',
        danger: true,
      });
      if (overrideReason === null) {
        return;
      }
    } else if (
      !(await this.doc.confirm('Post invoice', 'The invoice becomes payable to the vendor.'))
    ) {
      return;
    }
    const saved = await this.doc.run(
      () =>
        this.doc.api.post<Invoice>(
          `${API}/${invoice.id}:post`,
          { overrideReason },
          this.doc.options(),
        ),
      'Invoice posted.',
    );
    if (saved) {
      this.fill(saved);
    }
  }

  protected async cancel(): Promise<void> {
    if (!(await this.doc.confirm('Cancel invoice'))) {
      return;
    }
    const saved = await this.doc.run(
      () => this.doc.api.post<Invoice>(`${API}/${this.id}:cancel`, null, this.doc.options()),
      'Invoice cancelled.',
    );
    if (saved) {
      this.fill(saved);
    }
  }
}
