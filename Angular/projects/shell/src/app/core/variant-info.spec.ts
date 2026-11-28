import { parseQuantities, parseUnits } from './variant-info';

describe('unit entry', () => {
  it('reads roll lengths', () => {
    expect(parseQuantities('42.5, 38 40')).toEqual([42.5, 38, 40]);
    expect(parseUnits('ROLL', '42.5, 38')).toEqual([
      { quantity: 42.5, lotNumber: null },
      { quantity: 38, lotNumber: null },
    ]);
  });

  it('rejects a bad roll length instead of dropping it', () => {
    expect(parseUnits('ROLL', '42, abc')).toBeNull();
    expect(parseUnits('ROLL', '42, -1')).toBeNull();
  });

  it('makes one unit per piece', () => {
    expect(parseUnits('PIECE', '3')).toHaveLength(3);
    expect(parseUnits('PIECE', '2.5')).toBeNull();
  });

  it('reads lot and quantity pairs', () => {
    expect(parseUnits('LOT', 'L101:50, L102:40')).toEqual([
      { quantity: 50, lotNumber: 'L101' },
      { quantity: 40, lotNumber: 'L102' },
    ]);
    expect(parseUnits('LOT', 'L101')).toBeNull();
  });

  it('needs no units for untracked items', () => {
    expect(parseUnits('NONE', '')).toEqual([]);
  });
});
