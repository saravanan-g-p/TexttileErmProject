import { Column } from '@erp/shared';

export type ReportFilter = 'range' | 'site' | 'vendor' | 'asOf';

export interface ReportTotal {
  readonly label: string;
  readonly value: unknown;
  readonly type?: 'money' | 'qty' | 'number' | 'percent';
}

/** A read-only report: where it comes from, its filters, its columns and the totals under the table. */
export interface ReportDef {
  readonly title: string;
  readonly description: string;
  readonly api: string;
  readonly filters: readonly ReportFilter[];
  /** Columns, given the response (some reports have columns that depend on configuration, such as ageing buckets). */
  readonly columns: (data: unknown) => readonly Column[];
  readonly rows: (data: unknown) => readonly Record<string, unknown>[];
  readonly totals?: (data: unknown) => readonly ReportTotal[];
  readonly fileName: string;
}
