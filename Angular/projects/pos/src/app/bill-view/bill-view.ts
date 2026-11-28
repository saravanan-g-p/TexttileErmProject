import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, Notify, Session, today } from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { Bill, POS, SALES_API } from '../pos-api';
import { Receipt } from '../receipt/receipt';

/** One bill: reprint, cancel (same day, nothing returned), or start a return. */
@Component({
  selector: 'pos-bill-view',
  imports: [RouterLink, Receipt],
  templateUrl: './bill-view.html',
  styleUrl: './bill-view.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BillView {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly session = inject(Session);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;
  protected readonly bill = signal<Bill | null>(null);
  protected readonly busy = signal(false);
  protected readonly canCancel = computed(() => {
    const b = this.bill();
    return (
      !!b &&
      b.status === 'FINALIZED' &&
      b.businessDate === today() &&
      b.lines.every((l) => l.returnedQuantity === 0) &&
      this.session.has(POS.BILL_CANCEL)
    );
  });
  protected readonly canReturn = computed(
    () => this.bill()?.status === 'FINALIZED' && this.session.has(POS.RETURN_CREATE),
  );

  constructor() {
    this.api.get<Bill>(`${SALES_API}/bills/${this.id}`).subscribe({
      next: (bill) => this.bill.set(bill),
      error: (error: unknown) => this.notify.error(error),
    });
  }

  protected print(): void {
    window.print();
  }

  protected async cancel(): Promise<void> {
    const bill = this.bill();
    if (!bill) {
      return;
    }
    const reason = await this.notify.confirm({
      title: 'Cancel bill',
      message: `Bill ${bill.number} is cancelled, the goods go back into stock and the payments are reversed.`,
      input: 'Reason',
      confirmLabel: 'Cancel bill',
      danger: true,
    });
    if (reason === null) {
      return;
    }
    this.busy.set(true);
    try {
      this.bill.set(
        await firstValueFrom(
          this.api.post<Bill>(
            `${SALES_API}/bills/${bill.id}:cancel`,
            { reason },
            { version: bill.version },
          ),
        ),
      );
      this.notify.success('Bill cancelled.');
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }
}
