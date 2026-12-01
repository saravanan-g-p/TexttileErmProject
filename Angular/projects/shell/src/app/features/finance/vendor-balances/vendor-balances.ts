import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api, Column, DataTable, Notify, Page } from '@erp/shared';
import { Subject, debounceTime, switchMap, tap } from 'rxjs';

interface Balance {
  readonly vendorId: string;
  readonly vendorCode: string;
  readonly vendorName: string;
  readonly invoiced: number;
  readonly paidAndAdjusted: number;
  readonly balance: number;
  readonly overdue: number;
}

/** What each vendor is owed: invoiced, paid or adjusted, balance and overdue. */
@Component({
  selector: 'erp-vendor-balances',
  imports: [FormsModule, DataTable],
  templateUrl: './vendor-balances.html',
  styleUrl: './vendor-balances.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VendorBalances {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly router = inject(Router);
  protected readonly rows = signal<Balance[]>([]);
  protected readonly page = signal<Page<Balance> | null>(null);
  protected readonly loading = signal(true);
  protected filters = { q: '', outstandingOnly: true };
  private readonly reload = new Subject<number>();

  protected readonly columns: Column<Balance>[] = [
    { key: 'vendorCode', label: 'Code', type: 'mono' },
    { key: 'vendorName', label: 'Vendor' },
    { key: 'invoiced', label: 'Invoiced', type: 'money' },
    { key: 'paidAndAdjusted', label: 'Paid and adjusted', type: 'money' },
    { key: 'balance', label: 'Balance', type: 'money' },
    { key: 'overdue', label: 'Overdue', type: 'money' },
  ];

  constructor() {
    this.reload
      .pipe(
        debounceTime(200),
        tap(() => this.loading.set(true)),
        switchMap((page) =>
          this.api.get<Page<Balance>>('finance-reporting/v1/vendor-balances', {
            ...this.filters,
            page,
            size: 50,
          }),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe({
        next: (page) => {
          this.loading.set(false);
          this.rows.set(page.items);
          this.page.set(page);
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.notify.error(error);
        },
      });
    this.refresh();
  }

  protected refresh(page = 0): void {
    this.reload.next(page);
  }

  protected open(row: Balance): void {
    void this.router.navigate(['/finance/vendors', row.vendorId]);
  }
}
