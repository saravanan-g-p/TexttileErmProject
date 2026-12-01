import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { Page } from '../../api/api';
import { formatDate, formatDateTime, formatMoney, formatQty } from '../format';
import { StatusBadge } from '../status-badge/status-badge';

export type ColumnType =
  'text' | 'mono' | 'money' | 'qty' | 'date' | 'datetime' | 'status' | 'bool' | 'number';

export interface Column<T = Record<string, unknown>> {
  readonly key: string;
  readonly label: string;
  readonly type?: ColumnType;
  /** Derives the cell from the row; defaults to row[key]. */
  readonly value?: (row: T) => unknown;
}

const NUMERIC: ReadonlySet<ColumnType> = new Set(['money', 'qty', 'number']);

/**
 * The list table every screen uses: typed column formats, row navigation by mouse and keyboard, a
 * loading and an empty state, and a pager for paged endpoints.
 */
@Component({
  selector: 'erp-data-table',
  imports: [StatusBadge],
  templateUrl: './data-table.html',
  styleUrl: './data-table.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DataTable<T> {
  readonly columns = input.required<readonly Column<T>[]>();
  readonly rows = input<readonly T[] | null>([]);
  readonly loading = input(false);
  readonly emptyText = input('Nothing to show yet.');
  readonly page = input<Pick<Page<T>, 'page' | 'totalPages' | 'totalItems'> | null>(null);
  readonly clickable = input(false);
  readonly rowClick = output<T>();
  readonly pageChange = output<number>();

  protected readonly safeRows = computed(() => this.rows() ?? []);

  protected raw(row: T, column: Column<T>): unknown {
    return column.value ? column.value(row) : (row as Record<string, unknown>)[column.key];
  }

  protected text(row: T, column: Column<T>): string {
    const value = this.raw(row, column);
    switch (column.type) {
      case 'money':
        return formatMoney(value);
      case 'qty':
      case 'number':
        return formatQty(value);
      case 'date':
        return formatDate(value);
      case 'datetime':
        return formatDateTime(value);
      case 'bool':
        return value ? 'Yes' : 'No';
      default:
        return value === null || value === undefined ? '' : String(value);
    }
  }

  protected status(row: T, column: Column<T>): string | boolean | null {
    const value = this.raw(row, column);
    return typeof value === 'string' || typeof value === 'boolean' ? value : null;
  }

  protected numeric(column: Column<T>): boolean {
    return NUMERIC.has(column.type ?? 'text');
  }

  protected open(row: T): void {
    if (this.clickable()) {
      this.rowClick.emit(row);
    }
  }
}
