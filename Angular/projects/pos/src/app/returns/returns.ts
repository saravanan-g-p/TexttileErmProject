import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { LowerCasePipe } from '@angular/common';
import {
  Api,
  ErpDatePipe,
  HumanizePipe,
  MoneyPipe,
  Notify,
  QtyPipe,
  Session,
  StatusBadge,
  newIdempotencyKey,
  round2,
  toNumber,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { Bill, BillLine, SALES_API } from '../pos-api';

interface SalesReturn {
  readonly id: string;
  readonly number: string;
  readonly billNumber: string;
  readonly refundMode: 'CASH' | 'CREDIT_NOTE';
  readonly amount: number;
  readonly creditNoteNumber: string | null;
}

interface CreditNote {
  readonly number: string;
  readonly issueDate: string;
  readonly amount: number;
  readonly balance: number;
  readonly status: string;
}

interface ReturnRow {
  readonly line: BillLine;
  readonly returnable: number;
  quantity: number | null;
}

/** Customer returns against a bill: refund in cash or as a credit note the customer spends later. */
@Component({
  selector: 'pos-returns',
  imports: [FormsModule, LowerCasePipe, MoneyPipe, QtyPipe, ErpDatePipe, HumanizePipe, StatusBadge],
  templateUrl: './returns.html',
  styleUrl: './returns.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Returns {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly session = inject(Session);
  protected readonly bill = signal<Bill | null>(null);
  protected readonly rows = signal<ReturnRow[]>([]);
  protected readonly result = signal<SalesReturn | null>(null);
  protected readonly note = signal<CreditNote | null>(null);
  protected readonly busy = signal(false);
  protected number = inject(ActivatedRoute).snapshot.queryParamMap.get('bill') ?? '';
  protected noteNumber = '';
  protected form = { reason: '', refundMode: 'CREDIT_NOTE' as 'CASH' | 'CREDIT_NOTE' };
  private idempotencyKey = newIdempotencyKey();

  constructor() {
    if (this.number) {
      void this.find();
    }
  }

  protected async find(): Promise<void> {
    const number = this.number.trim();
    this.bill.set(null);
    this.rows.set([]);
    this.result.set(null);
    if (!number) {
      return;
    }
    try {
      const bill = await firstValueFrom(
        this.api.get<Bill>(`${SALES_API}/bills/by-number`, { number }),
      );
      this.bill.set(bill);
      this.rows.set(
        bill.lines
          .map((line) => ({
            line,
            returnable: round3(line.quantity - line.returnedQuantity),
            quantity: null,
          }))
          .filter((r) => r.returnable > 0),
      );
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  /** The refund per line, pro rata to what the customer paid for it. */
  protected refund(row: ReturnRow): number {
    const q = toNumber(row.quantity) ?? 0;
    return row.line.quantity ? round2((row.line.netAmount * q) / row.line.quantity) : 0;
  }

  protected total(): number {
    return round2(this.rows().reduce((sum, r) => sum + this.refund(r), 0));
  }

  protected async post(): Promise<void> {
    const bill = this.bill();
    if (!bill || this.busy()) {
      return;
    }
    const lines = this.rows()
      .filter((r) => (toNumber(r.quantity) ?? 0) > 0)
      .map((r) => ({ billLineId: r.line.id, quantity: toNumber(r.quantity) }));
    if (!lines.length) {
      this.notify.error(new Error('Enter what is being returned.'));
      return;
    }
    this.busy.set(true);
    try {
      const result = await firstValueFrom(
        this.api.post<SalesReturn>(
          `${SALES_API}/sales-returns`,
          {
            billId: bill.id,
            locationId: this.session.currentLocationId(),
            reason: this.form.reason.trim(),
            refundMode: this.form.refundMode,
            lines,
          },
          { idempotencyKey: this.idempotencyKey },
        ),
      );
      this.result.set(result);
      this.idempotencyKey = newIdempotencyKey();
      this.notify.success(`Return ${result.number} saved.`);
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }

  protected reset(): void {
    this.number = '';
    this.form = { reason: '', refundMode: 'CREDIT_NOTE' };
    this.bill.set(null);
    this.rows.set([]);
    this.result.set(null);
  }

  protected async checkNote(): Promise<void> {
    this.note.set(null);
    const number = this.noteNumber.trim();
    if (!number) {
      return;
    }
    try {
      this.note.set(
        await firstValueFrom(
          this.api.get<CreditNote>(`${SALES_API}/credit-notes/by-number`, { number }),
        ),
      );
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }
}

function round3(value: number): number {
  return Math.round(value * 1000) / 1000;
}
