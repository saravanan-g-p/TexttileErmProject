import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, MoneyPipe, Page, Session, today } from '@erp/shared';
import { Observable, catchError, firstValueFrom, map, of } from 'rxjs';
import { NAV } from '../../core/nav';
import { P } from '../../core/permissions';

/** Something waiting for this user, with the screen that deals with it. */
interface Task {
  readonly label: string;
  readonly count: number;
  readonly link: string;
  readonly query?: Record<string, string>;
}

interface Today {
  readonly netSales: number;
  readonly grossMargin: number;
  readonly bills: number;
}

/** The start page: today's sales, what is waiting for this user, and the screens they use. */
@Component({
  selector: 'erp-home',
  imports: [RouterLink, MoneyPipe],
  templateUrl: './home.html',
  styleUrl: './home.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Home {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  protected readonly tasks = signal<Task[] | null>(null);
  protected readonly sales = signal<Today | null>(null);
  protected readonly shortcuts = computed(() =>
    NAV.map((group) => ({
      ...group,
      items: group.items.filter((i) => !i.permissions.length || this.session.has(...i.permissions)),
    })).filter((g) => g.items.length),
  );

  constructor() {
    void this.load();
  }

  private count(path: string, query: Record<string, string | null>): Observable<number> {
    return this.api.get<Page<unknown>>(path, { ...query, size: 1 }).pipe(
      map((page) => page.totalItems),
      catchError(() => of(0)),
    );
  }

  private async load(): Promise<void> {
    const location = this.session.currentLocationId();
    const checks: { when: boolean; task: Omit<Task, 'count'>; count: () => Observable<number> }[] =
      [
        {
          when: this.session.has(P.PURCHASE_ORDER_APPROVE),
          task: { label: 'Purchase orders to approve', link: '/purchasing/orders' },
          count: () => this.count('purchase/v1/purchase-orders', { status: 'SUBMITTED' }),
        },
        {
          when: this.session.has(P.PURCHASE_GRN_POST, P.PURCHASE_QC_RECORD),
          task: { label: 'Goods receipts not posted', link: '/purchasing/grns' },
          count: () => this.count('purchase/v1/grns', { status: 'DRAFT', locationId: location }),
        },
        {
          when: this.session.has(P.PURCHASE_INVOICE_MANAGE),
          task: { label: 'Vendor invoices in draft', link: '/purchasing/invoices' },
          count: () => this.count('purchase/v1/invoices', { status: 'DRAFT' }),
        },
        {
          when: this.session.has(P.INVENTORY_ADJUST_APPROVE),
          task: { label: 'Stock adjustments to approve', link: '/inventory/adjustments' },
          count: () =>
            this.count('inventory-sales/v1/stock-adjustments', {
              status: 'PENDING',
              locationId: location,
            }),
        },
        {
          when: this.session.has(P.TRANSFER_DISPATCH),
          task: { label: 'Transfers to dispatch', link: '/inventory/transfers' },
          count: () =>
            this.count('inventory-sales/v1/transfers', {
              status: 'REQUESTED',
              locationId: location,
            }),
        },
        {
          when: this.session.has(P.TRANSFER_RECEIVE),
          task: { label: 'Transfers in transit', link: '/inventory/transfers' },
          count: () =>
            this.count('inventory-sales/v1/transfers', {
              status: 'DISPATCHED',
              locationId: location,
            }),
        },
        {
          when: this.session.has(P.MFG_ORDER_MANAGE, P.MFG_ORDER_COMPLETE),
          task: { label: 'Production orders in progress', link: '/manufacturing/orders' },
          count: () =>
            this.count('inventory-sales/v1/production-orders', {
              status: 'IN_PROGRESS',
              locationId: location,
            }),
        },
      ];
    const active = checks.filter((c) => c.when);
    const counts = await Promise.all(active.map((c) => firstValueFrom(c.count())));
    this.tasks.set(
      active.map((c, i) => ({ ...c.task, count: counts[i] })).filter((t) => t.count > 0),
    );

    if (this.session.has(P.REPORT_VIEW, P.FINANCE_VIEW)) {
      const day = today();
      const summary = await firstValueFrom(
        this.api
          .get<{ netSales: number; grossMargin: number; days: { bills: number }[] }>(
            'finance-reporting/v1/reports/sales-summary',
            {
              from: day,
              to: day,
              locationId: location,
            },
          )
          .pipe(catchError(() => of(null))),
      );
      if (summary) {
        this.sales.set({
          netSales: summary.netSales,
          grossMargin: summary.grossMargin,
          bills: summary.days.reduce((s, d) => s + d.bills, 0),
        });
      }
    }
  }
}
