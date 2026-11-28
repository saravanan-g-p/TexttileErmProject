import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import {
  Api,
  DataTable,
  Lookup,
  Lookups,
  Notify,
  Session,
  formatMoney,
  formatQty,
  today,
} from '@erp/shared';
import { firstValueFrom } from 'rxjs';
import { saveFile, toCsv } from '../../../core/download';
import { ReportDef, ReportTotal } from '../report';

/** Renders any {@link ReportDef}: filters, table, totals and a CSV download of what is shown. */
@Component({
  selector: 'erp-report-page',
  imports: [FormsModule, DataTable, Lookup],
  templateUrl: './report-page.html',
  styleUrl: './report-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReportPage {
  protected readonly def = inject(ActivatedRoute).snapshot.data['report'] as ReportDef;
  private readonly api = inject(Api);
  private readonly notify = inject(Notify);
  private readonly lookups = inject(Lookups);
  protected readonly sites = this.lookups.sites();
  protected readonly vendors = this.lookups.vendors();
  protected readonly data = signal<unknown>(null);
  protected readonly loading = signal(false);
  protected readonly columns = computed(() =>
    this.data() === null ? [] : this.def.columns(this.data()),
  );
  protected readonly rows = computed(() =>
    this.data() === null ? [] : this.def.rows(this.data()),
  );
  protected readonly totals = computed(() =>
    this.data() === null || !this.def.totals ? [] : this.def.totals(this.data()),
  );
  protected filters: Record<string, string | null> = {
    from: firstOfMonth(),
    to: today(),
    asOf: today(),
    locationId: inject(Session).currentLocationId(),
    vendorId: null,
  };

  constructor() {
    void this.load();
  }

  protected has(filter: string): boolean {
    return this.def.filters.includes(filter as never);
  }

  protected async load(): Promise<void> {
    const query: Record<string, string | null> = {};
    if (this.has('range')) {
      query['from'] = this.filters['from'];
      query['to'] = this.filters['to'];
    }
    if (this.has('asOf')) {
      query['asOf'] = this.filters['asOf'];
    }
    if (this.has('site')) {
      query['locationId'] = this.filters['locationId'];
    }
    if (this.has('vendor')) {
      query['vendorId'] = this.filters['vendorId'];
    }
    this.loading.set(true);
    try {
      this.data.set(await firstValueFrom(this.api.get<unknown>(this.def.api, query)));
    } catch (error: unknown) {
      this.notify.error(error);
    } finally {
      this.loading.set(false);
    }
  }

  protected show(total: ReportTotal): string {
    switch (total.type) {
      case 'qty':
      case 'number':
        return formatQty(total.value);
      case 'percent':
        return total.value === null || total.value === undefined
          ? ''
          : `${formatQty(total.value)}%`;
      default:
        return formatMoney(total.value);
    }
  }

  protected download(): void {
    const suffix = this.has('range')
      ? `${this.filters['from']}-${this.filters['to']}`
      : (this.filters['asOf'] ?? today());
    saveFile(`${this.def.fileName}-${suffix}.csv`, toCsv(this.columns(), this.rows()));
  }
}

function firstOfMonth(): string {
  return `${today().slice(0, 8)}01`;
}
