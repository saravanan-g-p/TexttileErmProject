import { Column, formatDate } from '@erp/shared';

/** Saves text as a file in the browser. */
export function saveFile(name: string, text: string, type = 'text/csv;charset=utf-8'): void {
  const url = URL.createObjectURL(new Blob([text], { type }));
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Rows as CSV (RFC 4180). Cells that a spreadsheet would run as a formula are prefixed with an apostrophe. */
export function toCsv<T>(columns: readonly Column<T>[], rows: readonly T[]): string {
  const cell = (value: unknown, column: Column<T>): string => {
    let text =
      value === null || value === undefined
        ? ''
        : column.type === 'date'
          ? formatDate(value)
          : String(value);
    if (/^[=+\-@\t\r]/.test(text) && !(typeof value === 'number')) {
      text = `'${text}`;
    }
    return /[",\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
  };
  const lines = [columns.map((c) => cell(c.label, { ...c, type: 'text' })).join(',')];
  for (const row of rows) {
    lines.push(
      columns
        .map((c) => cell(c.value ? c.value(row) : (row as Record<string, unknown>)[c.key], c))
        .join(','),
    );
  }
  return `${lines.join('\r\n')}\r\n`;
}
