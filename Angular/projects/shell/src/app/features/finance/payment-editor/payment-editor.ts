import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDatePipe,
  HumanizePipe,
  Lookup,
  Lookups,
  MoneyPipe,
  Session,
  StatusBadge,
  newIdempotencyKey,
  round2,
  toNumber,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { PAYMENT_METHODS } from '../finance.resources';
import { OpenInvoice } from '../vendor-account/vendor-account';

interface Payment {
  readonly id: string;
  readonly number: string;
  readonly vendorId: string;
  readonly vendorName: string;
  readonly locationCode: string;
  readonly paymentDate: string;
  readonly methodCode: string;
  readonly reference: string | null;
  readonly amount: number;
  readonly unallocatedAmount: number;
  readonly status: string;
  readonly remarks: string | null;
  readonly cancelReason: string | null;
  readonly version: number;
  readonly allocations: {
    invoiceId: string;
    invoiceNumber: string;
    vendorInvoiceNo: string;
    amount: number;
  }[];
}

interface Allocation extends OpenInvoice {
  amount: number | null;
}

const API = 'finance-reporting/v1/vendor-payments';

/** Record a payment to a vendor against chosen invoices (or oldest first), or view and cancel one. */
@Component({
  selector: 'erp-payment-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, ErpDatePipe, HumanizePipe, StatusBadge],
  templateUrl: './payment-editor.html',
  styleUrl: './payment-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class PaymentEditor {
  protected readonly doc = inject(DocState<Payment>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);
  private readonly route = inject(ActivatedRoute).snapshot;

  protected readonly id = this.route.paramMap.get('id');
  protected readonly methods = PAYMENT_METHODS;
  protected readonly vendors = this.lookups.vendors();
  protected readonly sites = this.lookups.sites();
  protected readonly canRecord = computed(() => this.session.has(P.FINANCE_PAYMENT_RECORD));
  protected readonly invoices = signal<Allocation[]>([]);
  protected form = {
    vendorId: this.route.queryParamMap.get('vendorId'),
    locationId: this.session.currentLocationId(),
    paymentDate: today(),
    methodCode: 'BANK_TRANSFER',
    reference: '',
    amount: null as number | null,
    remarks: '',
  };
  protected chooseInvoices = false;
  /** One key per form, so a retried click never records the payment twice. */
  private readonly idempotencyKey = newIdempotencyKey();

  constructor() {
    if (this.id) {
      void this.doc.load(`${API}/${this.id}`);
    } else if (this.form.vendorId) {
      void this.vendorPicked(this.form.vendorId);
    }
  }

  protected async vendorPicked(vendorId: string | null): Promise<void> {
    this.form.vendorId = vendorId;
    this.invoices.set([]);
    if (!vendorId) {
      return;
    }
    try {
      const open = await firstValueFrom(
        this.doc.api.get<OpenInvoice[]>(`finance-reporting/v1/vendors/${vendorId}/open-invoices`),
      );
      this.invoices.set(open.map((i) => ({ ...i, amount: null })));
    } catch (error: unknown) {
      this.doc.notify.error(error);
    }
  }

  protected outstanding(): number {
    return round2(this.invoices().reduce((sum, i) => sum + i.outstanding, 0));
  }

  protected allocated(): number {
    return round2(this.invoices().reduce((sum, i) => sum + (toNumber(i.amount) ?? 0), 0));
  }

  protected fillAllocations(): void {
    let left = toNumber(this.form.amount) ?? 0;
    for (const i of this.invoices()) {
      const take = round2(Math.min(left, i.outstanding));
      i.amount = take > 0 ? take : null;
      left = round2(left - take);
    }
  }

  protected async save(): Promise<void> {
    const allocations = this.chooseInvoices
      ? this.invoices()
          .filter((i) => (toNumber(i.amount) ?? 0) > 0)
          .map((i) => ({ invoiceId: i.invoiceId, amount: i.amount }))
      : [];
    if (this.chooseInvoices && this.allocated() > (toNumber(this.form.amount) ?? 0)) {
      this.doc.notify.error(new Error('The invoices add up to more than the payment.'));
      return;
    }
    const body = {
      ...this.form,
      reference: this.form.reference || null,
      remarks: this.form.remarks || null,
      allocations,
    };
    const created = await this.doc.run(
      () => this.doc.api.post<Payment>(API, body, { idempotencyKey: this.idempotencyKey }),
      'Payment recorded.',
    );
    if (created) {
      void this.router.navigate(['/finance/payments', created.id], { replaceUrl: true });
    }
  }

  protected async cancel(): Promise<void> {
    const reason = await this.doc.reason('Cancel payment');
    if (reason !== null) {
      await this.doc.run(
        () =>
          this.doc.api.post<Payment>(`${API}/${this.id}:cancel`, { reason }, this.doc.options()),
        'Payment cancelled; invoices are open again.',
      );
    }
  }
}
