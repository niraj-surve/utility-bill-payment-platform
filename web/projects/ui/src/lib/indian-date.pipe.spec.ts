import { formatIndianDate } from './indian-date.pipe';

describe('formatIndianDate', () => {
  it('formats a plain date from its parts', () => {
    expect(formatIndianDate('2026-12-07')).toBe('7 Dec 2026');
    expect(formatIndianDate('2027-01-31')).toBe('31 Jan 2027');
  });

  it('shows date-times in India time', () => {
    // 09:30 UTC is 3:00 pm in India.
    expect(formatIndianDate('2026-11-21T09:30:00Z')).toBe('21 Nov 2026, 3:00 pm');
  });

  it('shows a dash for missing or invalid values', () => {
    expect(formatIndianDate(null)).toBe('—');
    expect(formatIndianDate('not a date')).toBe('—');
  });
});
