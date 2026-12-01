import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import {
  Api,
  ErpDatePipe,
  HumanizePipe,
  MoneyPipe,
  Notify,
  Session,
  addDays,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { saveFile, toCsv } from '../../../core/download';
import { P } from '../../../core/permissions';

interface LedgerRow {
  readonly entryDate: string;
  readonly entryType: string;
  readonly documentNumber: string;
  readonly reference: string | null;
  readonly dueDate: string | null;
  readonly debit: number;
  readonly credit: number;
  readonly balance: number;
}

interface VendorLedger {
  readonly vendorId: string;
  readonly vendorCode: string;
  readonly vendorName: string;
  readonly from: string;
  readonly to: string;
  readonly openingBalance: number;
  readonly totalDebit: number;
  readonly totalCredit: number;
  readonly closingBalance: number;
  readonly entries: LedgerRow[];
}

export interface OpenInvoice {
  readonly invoiceId: string;
  readonly number: string;
  readonly vendorInvoiceNo: string;
  readonly invoiceDate: string;
  readonly dueDate: string | null;
  readonly total: number;
  readonly settled: number;
  readonly outstanding: number;
  readonly daysOverdue: number;
}

/** One vendor's account: statement for a period, the invoices still open, and the way to pay. */
@Component({
  selector: 'erp-vendor-account',
  imports: [FormsModule, RouterLink, MoneyPipe, ErpDatePipe, HumanizePipe],
  templateUrl: './vendor-account.html',
  styleUrl: './vendor-account.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VendorAccount {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  protected readonly session = inject(Session);
  protected readonly vendorId = inject(ActivatedRoute).snapshot.paramMap.get('id')!;
  protected readonly ledger = signal<VendorLedger | null>(null);
  protected readonly open = signal<OpenInvoice[]>([]);
  protected readonly busy = signal(false);
  protected readonly canPay = computed(() => this.session.has(P.FINANCE_PAYMENT_RECORD));
  protected range = { from: addDays(today(), -90), to: today() };

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    try {
      const [ledger, open] = await Promise.all([
        firstValueFrom(
          this.api.get<VendorLedger>(
            `finance-reporting/v1/vendors/${this.vendorId}/ledger`,
            this.range,
          ),
        ),
        firstValueFrom(
          this.api.get<OpenInvoice[]>(
            `finance-reporting/v1/vendors/${this.vendorId}/open-invoices`,
          ),
        ),
      ]);
      this.ledger.set(ledger);
      this.open.set(open);
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  protected async applyCredits(): Promise<void> {
    this.busy.set(true);
    try {
      const result = await firstValueFrom(
        this.api.post<{ applied: number }>(
          `finance-reporting/v1/vendors/${this.vendorId}:apply-credits`,
        ),
      );
      this.notify.success(
        result.applied > 0
          ? `Applied ₹${result.applied} of credits to open invoices.`
          : 'No credits to apply.',
      );
      await this.load();
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  protected download(): void {
    const l = this.ledger();
    if (!l) {
      return;
    }
    const csv = toCsv<LedgerRow>(
      [
        { key: 'entryDate', label: 'Date', type: 'date' },
        { key: 'entryType', label: 'Type' },
        { key: 'documentNumber', label: 'Document' },
        { key: 'reference', label: 'Reference' },
        { key: 'dueDate', label: 'Due', type: 'date' },
        { key: 'debit', label: 'Debit' },
        { key: 'credit', label: 'Credit' },
        { key: 'balance', label: 'Balance' },
      ],
      l.entries,
    );
    saveFile(`statement-${l.vendorCode}-${l.from}-${l.to}.csv`, csv);
  }
}
