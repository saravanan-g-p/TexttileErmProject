import { Pipe, PipeTransform } from '@angular/core';

const MONEY = new Intl.NumberFormat('en-IN', {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});
const QTY = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 3 });
const DATE = new Intl.DateTimeFormat('en-IN', {
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  timeZone: 'Asia/Kolkata',
});
const DATETIME = new Intl.DateTimeFormat('en-IN', {
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  timeZone: 'Asia/Kolkata',
});

export function formatMoney(value: unknown): string {
  const n = toNumber(value);
  return n === null ? '' : `₹${MONEY.format(n)}`;
}

export function formatQty(value: unknown): string {
  const n = toNumber(value);
  return n === null ? '' : QTY.format(n);
}

/** A business date (yyyy-mm-dd) or an instant, shown in India time. */
export function formatDate(value: unknown): string {
  if (typeof value !== 'string' || !value) {
    return '';
  }
  const date = /^\d{4}-\d{2}-\d{2}$/.test(value)
    ? new Date(`${value}T12:00:00+05:30`)
    : new Date(value);
  return Number.isNaN(date.getTime()) ? value : DATE.format(date);
}

export function formatDateTime(value: unknown): string {
  if (typeof value !== 'string' || !value) {
    return '';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : DATETIME.format(date);
}

export function toNumber(value: unknown): number | null {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  const n = typeof value === 'number' ? value : Number(value);
  return Number.isFinite(n) ? n : null;
}

/** Rounds a money amount to paise, avoiding binary drift in sums. */
export function round2(value: number): number {
  return Math.round((value + Number.EPSILON) * 100) / 100;
}

/** Today's business date in India time, as yyyy-mm-dd. */
export function today(): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
}

export function addDays(isoDate: string, days: number): string {
  const date = new Date(`${isoDate}T12:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

/** Readable status text: PARTIALLY_RECEIVED becomes "Partially received". */
export function humanize(value: unknown): string {
  if (typeof value !== 'string' || !value) {
    return '';
  }
  const text = value.replace(/_/g, ' ').toLowerCase();
  return text.charAt(0).toUpperCase() + text.slice(1);
}

export type Tone = 'neutral' | 'success' | 'warning' | 'danger' | 'primary';

const TONES: Record<string, Tone> = {
  ACTIVE: 'success',
  POSTED: 'success',
  APPROVED: 'success',
  RECEIVED: 'success',
  COMPLETED: 'success',
  FINALIZED: 'success',
  MATCHED: 'success',
  CLOSED: 'neutral',
  OPEN: 'primary',
  DRAFT: 'neutral',
  PENDING: 'warning',
  SUBMITTED: 'warning',
  REQUESTED: 'warning',
  RELEASED: 'primary',
  IN_PROGRESS: 'primary',
  DISPATCHED: 'primary',
  PARTIALLY_RECEIVED: 'primary',
  MISMATCH: 'warning',
  INACTIVE: 'neutral',
  CANCELLED: 'danger',
  REJECTED: 'danger',
  REDEEMED: 'neutral',
  QC_PENDING: 'warning',
  QC_RECORDED: 'success',
  RECORDED: 'success',
  PARTIALLY_SETTLED: 'primary',
  SETTLED: 'success',
  UNPAID: 'warning',
};

export function toneOf(status: unknown): Tone {
  return typeof status === 'string' ? (TONES[status] ?? 'neutral') : 'neutral';
}

@Pipe({ name: 'money' })
export class MoneyPipe implements PipeTransform {
  transform(value: unknown): string {
    return formatMoney(value);
  }
}

@Pipe({ name: 'qty' })
export class QtyPipe implements PipeTransform {
  transform(value: unknown): string {
    return formatQty(value);
  }
}

@Pipe({ name: 'erpDate' })
export class ErpDatePipe implements PipeTransform {
  transform(value: unknown): string {
    return formatDate(value);
  }
}

@Pipe({ name: 'erpDateTime' })
export class ErpDateTimePipe implements PipeTransform {
  transform(value: unknown): string {
    return formatDateTime(value);
  }
}

@Pipe({ name: 'humanize' })
export class HumanizePipe implements PipeTransform {
  transform(value: unknown): string {
    return humanize(value);
  }
}
