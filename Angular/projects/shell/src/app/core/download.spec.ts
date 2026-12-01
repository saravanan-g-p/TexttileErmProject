import { toCsv } from './download';

describe('toCsv', () => {
  it('quotes commas and quotes, and keeps numbers as numbers', () => {
    const csv = toCsv(
      [
        { key: 'name', label: 'Name' },
        { key: 'amount', label: 'Amount', type: 'money' },
      ],
      [{ name: 'Silk, "pure"', amount: 1250.5 }],
    );
    expect(csv).toBe('Name,Amount\r\n"Silk, ""pure""",1250.5\r\n');
  });

  it('stops a cell from running as a spreadsheet formula', () => {
    const csv = toCsv([{ key: 'v', label: 'V' }], [{ v: '=HYPERLINK("x")' }, { v: -5 }]);
    expect(csv.split('\r\n')[1]).toBe(`"'=HYPERLINK(""x"")"`);
    expect(csv.split('\r\n')[2]).toBe('-5');
  });
});
