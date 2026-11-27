import { formatRupees } from './money.pipe';

describe('formatRupees', () => {
  it('groups the Indian way: thousands, then lakhs and crores', () => {
    expect(formatRupees('1845.00')).toBe('₹1,845.00');
    expect(formatRupees('184500.00')).toBe('₹1,84,500.00');
    expect(formatRupees('12345678.90')).toBe('₹1,23,45,678.90');
  });

  it('leaves small amounts ungrouped', () => {
    expect(formatRupees('1.00')).toBe('₹1.00');
    expect(formatRupees('999.99')).toBe('₹999.99');
  });

  it('keeps every paisa exactly, with no floating point involved', () => {
    expect(formatRupees('0.10')).toBe('₹0.10');
    expect(formatRupees('9007199254740993.01')).toBe('₹9,00,71,99,25,47,40,993.01'); // beyond a double's precision
  });

  it('shows a dash for anything that is not a two-decimal amount', () => {
    expect(formatRupees('1845')).toBe('—');
    expect(formatRupees('18.456')).toBe('—');
    expect(formatRupees(null)).toBe('—');
  });

  it('handles negative amounts (refunds, later)', () => {
    expect(formatRupees('-1845.00')).toBe('-₹1,845.00');
  });
});
