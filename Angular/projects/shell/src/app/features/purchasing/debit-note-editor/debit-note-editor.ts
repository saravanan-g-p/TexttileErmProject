import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import {
  ErpDatePipe,
  HumanizePipe,
  Lookup,
  LookupSource,
  Lookups,
  MoneyPipe,
  Page,
  Session,
} from '@erp/shared';
import { map } from 'rxjs';
import { DocState } from '../../../core/doc';
import { P } from '../../../core/permissions';
import { Invoice } from '../invoice-editor/invoice-editor';
import { DEBIT_NOTE_REASONS } from '../purchasing.resources';

interface DebitNote {
  readonly id: string;
  readonly number: string;
  readonly vendorName: string;
  readonly noteDate: string;
  readonly purchaseReturnId: string | null;
  readonly invoiceId: string | null;
  readonly reasonCode: string;
  readonly remarks: string | null;
  readonly amount: number;
  readonly taxAmount: number;
  readonly total: number;
}

/** A debit note raised by hand on a vendor (price difference, shortage, damage), optionally against an invoice. */
@Component({
  selector: 'erp-debit-note-editor',
  imports: [FormsModule, RouterLink, Lookup, MoneyPipe, ErpDatePipe, HumanizePipe],
  templateUrl: './debit-note-editor.html',
  styleUrl: './debit-note-editor.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [DocState],
})
export class DebitNoteEditor {
  protected readonly doc = inject(DocState<DebitNote & { version?: number }>);
  protected readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly lookups = inject(Lookups);

  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  protected readonly reasons = DEBIT_NOTE_REASONS;
  protected readonly vendors = this.lookups.vendors();
  protected readonly sites = this.lookups.sites();
  protected readonly canManage = computed(() => this.session.has(P.PURCHASE_INVOICE_MANAGE));
  protected form = {
    vendorId: null as string | null,
    locationId: this.session.currentLocationId(),
    reasonCode: 'PRICE_DIFFERENCE',
    invoiceId: null as string | null,
    amount: null as number | null,
    taxAmount: null as number | null,
    remarks: '',
  };
  protected invoices: LookupSource<Invoice> = this.invoiceSource(null);

  constructor() {
    if (this.id) {
      void this.doc.load(`purchase/v1/debit-notes/${this.id}`);
    }
  }

  protected vendorPicked(vendorId: string | null): void {
    this.form.vendorId = vendorId;
    this.form.invoiceId = null;
    this.invoices = this.invoiceSource(vendorId);
  }

  private invoiceSource(vendorId: string | null): LookupSource<Invoice> {
    return {
      search: (q) =>
        this.doc.api
          .get<Page<Invoice>>('purchase/v1/invoices', { vendorId, status: 'POSTED', size: 50 })
          .pipe(
            map((page) =>
              page.items
                .filter(
                  (i) =>
                    !q ||
                    `${i.number} ${i.vendorInvoiceNo}`.toLowerCase().includes(q.toLowerCase()),
                )
                .map((i) => ({
                  id: i.id,
                  label: `${i.number} · ${i.vendorInvoiceNo}`,
                  sub: i.vendorName,
                  data: i,
                })),
            ),
          ),
    };
  }

  protected async save(): Promise<void> {
    if (
      !(await this.doc.confirm(
        'Raise debit note',
        'The amount is credited against what the vendor is owed.',
      ))
    ) {
      return;
    }
    const created = await this.doc.run(
      () =>
        this.doc.api.post<DebitNote>('purchase/v1/debit-notes', {
          ...this.form,
          remarks: this.form.remarks.trim(),
        }),
      'Debit note raised.',
    );
    if (created) {
      void this.router.navigate(['/purchasing/debit-notes', created.id], { replaceUrl: true });
    }
  }
}
