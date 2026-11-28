import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Api, Column, DataTable, Notify, Page, Session, today } from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { Bill, SALES_API } from '../pos-api';

/** Bills at this counter's site, by day; open one to reprint, cancel or return against it. */
@Component({
  selector: 'pos-bills',
  imports: [FormsModule, DataTable],
  templateUrl: './bills.html',
  styleUrl: './bills.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Bills {
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly session = inject(Session);
  protected readonly page = signal<Page<Bill> | null>(null);
  protected readonly loading = signal(false);
  protected filters = { from: today(), to: today(), q: '' };

  protected readonly columns: Column<Bill>[] = [
    { key: 'number', label: 'Bill', type: 'mono' },
    { key: 'createdAt', label: 'Time', type: 'datetime' },
    { key: 'customerName', label: 'Customer' },
    { key: 'items', label: 'Lines', type: 'number', value: (b) => b.lines?.length ?? null },
    { key: 'total', label: 'Total', type: 'money' },
    { key: 'status', label: 'Status', type: 'status' },
  ];

  constructor() {
    void this.load();
  }

  protected async load(page = 0): Promise<void> {
    this.loading.set(true);
    try {
      this.page.set(
        await firstValueFrom(
          this.api.get<Page<Bill>>(`${SALES_API}/bills`, {
            ...this.filters,
            locationId: this.session.currentLocationId(),
            page,
            size: 50,
          }),
        ),
      );
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.loading.set(false);
    }
  }

  protected open(bill: Bill): void {
    void this.router.navigate([bill.id], { relativeTo: this.route });
  }
}
