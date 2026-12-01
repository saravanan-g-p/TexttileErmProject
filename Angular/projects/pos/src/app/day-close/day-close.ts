import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  Api,
  ErpDateTimePipe,
  HumanizePipe,
  MoneyPipe,
  Notify,
  Session,
  StatusBadge,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { POS, SALES_API } from '../pos-api';

interface DaySummary {
  readonly businessDate: string;
  readonly status: 'OPEN' | 'CLOSED';
  readonly billCount: number;
  readonly cancelledCount: number;
  readonly grossSales: number;
  readonly discounts: number;
  readonly roundOff: number;
  readonly netSales: number;
  readonly costOfSales: number;
  readonly returnCount: number;
  readonly returns: number;
  readonly cashRefunds: number;
  readonly creditNotesIssued: number;
  readonly payments: { methodCode: string; amount: number }[];
  readonly cashInHand: number;
  readonly closedAt: string | null;
}

/** The counter's day: takings by method, cash that should be in the drawer, and the close that stops further billing. */
@Component({
  selector: 'pos-day-close',
  imports: [FormsModule, MoneyPipe, ErpDateTimePipe, HumanizePipe, StatusBadge],
  templateUrl: './day-close.html',
  styleUrl: './day-close.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DayClose {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly session = inject(Session);
  protected readonly day = signal<DaySummary | null>(null);
  protected readonly busy = signal(false);
  protected readonly canClose = computed(
    () => this.day()?.status === 'OPEN' && this.session.has(POS.DAY_CLOSE),
  );
  protected date = today();
  protected counted: number | null = null;

  constructor() {
    void this.load();
  }

  private path(): string {
    return `${SALES_API}/pos-days/${this.session.currentLocationId()}/${this.date}`;
  }

  protected async load(): Promise<void> {
    try {
      this.day.set(await firstValueFrom(this.api.get<DaySummary>(this.path())));
    } catch (error: unknown) {
      this.notify.error(error);
    }
  }

  protected difference(): number | null {
    const d = this.day();
    return d && this.counted !== null
      ? Math.round((this.counted - d.cashInHand) * 100) / 100
      : null;
  }

  protected async close(): Promise<void> {
    const d = this.day();
    if (!d) {
      return;
    }
    const diff = this.difference();
    const message =
      diff === null || diff === 0
        ? 'No more bills or returns can be made at this site for the day.'
        : `The cash counted differs from the expected cash by ₹${diff}. Close anyway? No more bills or returns can be made for the day.`;
    if (
      (await this.notify.confirm({
        title: 'Close the day',
        message,
        confirmLabel: 'Close the day',
        danger: diff !== null && diff !== 0,
      })) === null
    ) {
      return;
    }
    this.busy.set(true);
    try {
      this.day.set(await firstValueFrom(this.api.post<DaySummary>(`${this.path()}:close`)));
      this.notify.success('Day closed.');
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.busy.set(false);
    }
  }
}
