import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  Api,
  ErpDatePipe,
  ErpDateTimePipe,
  HumanizePipe,
  Lookup,
  Lookups,
  MoneyPipe,
  Notify,
  Page,
  Session,
  addDays,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { saveFile } from '../../../core/download';
import { P } from '../../../core/permissions';

interface VoucherLine {
  readonly lineNo: number;
  readonly ledgerCode: string;
  readonly partyCode: string | null;
  readonly debit: number;
  readonly credit: number;
}

interface Voucher {
  readonly id: string;
  readonly voucherType: string;
  readonly voucherDate: string;
  readonly locationCode: string | null;
  readonly sourceNumber: string;
  readonly partyCode: string | null;
  readonly narration: string | null;
  readonly amount: number;
  readonly exportBatchId: string | null;
  readonly lines: VoucherLine[];
}

interface Batch {
  readonly id: string;
  readonly number: string;
  readonly fromDate: string;
  readonly toDate: string;
  readonly locationId: string | null;
  readonly voucherCount: number;
  readonly totalAmount: number;
  readonly createdAt: string;
}

const TYPES = [
  'PURCHASE',
  'DEBIT_NOTE',
  'PAYMENT',
  'PAYMENT_REVERSAL',
  'SALES',
  'SALES_CANCEL',
  'SALES_RETURN',
];

/** Accounting vouchers built from posted documents, exported once per batch as CSV for the accounting package. */
@Component({
  selector: 'erp-vouchers',
  imports: [FormsModule, Lookup, MoneyPipe, ErpDatePipe, ErpDateTimePipe, HumanizePipe],
  templateUrl: './vouchers.html',
  styleUrl: './vouchers.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Vouchers {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly session = inject(Session);
  protected readonly sites = inject(Lookups).sites();
  protected readonly types = TYPES;
  protected readonly canExport = computed(() => this.session.has(P.FINANCE_VOUCHER_EXPORT));
  protected readonly vouchers = signal<Page<Voucher> | null>(null);
  protected readonly batches = signal<Batch[]>([]);
  protected readonly expanded = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected filters = {
    from: addDays(today(), -30),
    to: today(),
    type: '',
    exported: 'false',
    page: 0,
  };
  protected exportForm = {
    fromDate: addDays(today(), -30),
    toDate: today(),
    locationId: null as string | null,
  };

  constructor() {
    void this.load();
    void this.loadBatches();
  }

  protected async load(page = 0): Promise<void> {
    this.filters.page = page;
    try {
      this.vouchers.set(
        await firstValueFrom(
          this.api.get<Page<Voucher>>('finance-reporting/v1/vouchers', {
            ...this.filters,
            size: 50,
          }),
        ),
      );
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  private async loadBatches(): Promise<void> {
    try {
      this.batches.set(
        (
          await firstValueFrom(
            this.api.get<Page<Batch>>('finance-reporting/v1/voucher-exports', { size: 20 }),
          )
        ).items,
      );
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  protected toggle(id: string): void {
    this.expanded.update((current) => (current === id ? null : id));
  }

  protected async export(): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    try {
      const batch = await firstValueFrom(
        this.api.post<Batch>('finance-reporting/v1/voucher-exports', this.exportForm),
      );
      this.notify.success(
        `Batch ${batch.number}: ${batch.voucherCount} vouchers ready to download.`,
      );
      await Promise.all([this.loadBatches(), this.load()]);
      if (batch.voucherCount > 0) {
        await this.download(batch);
      }
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  protected async download(batch: Batch): Promise<void> {
    try {
      const csv = await firstValueFrom(
        this.api.text(`finance-reporting/v1/voucher-exports/${batch.id}/file`),
      );
      saveFile(`vouchers-${batch.number.replace(/[^A-Za-z0-9-]/g, '_')}.csv`, csv);
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }
}
