import { Pipe, PipeTransform } from '@angular/core';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/**
 * Dates as "7 Dec 2026"; date-times as "21 Nov 2026, 3:00 pm" in India time (UI/UX Design: Dates).
 *
 * A plain date ("2026-12-07") is formatted from its parts, never through a Date object, so it
 * can't shift to the previous day in a browser set to another time zone.
 */
@Pipe({ name: 'indianDate' })
export class IndianDatePipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    return formatIndianDate(value);
  }
}

export function formatIndianDate(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  const dateOnly = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (dateOnly) {
    const [, year, month, day] = dateOnly;
    return `${Number(day)} ${MONTHS[Number(month) - 1]} ${year}`;
  }
  const instant = new Date(value);
  if (Number.isNaN(instant.getTime())) {
    return '—';
  }
  const parts = new Intl.DateTimeFormat('en-IN', {
    timeZone: 'Asia/Kolkata',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
    hour12: true,
  }).formatToParts(instant);
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? '';
  return `${part('day')} ${part('month')} ${part('year')}, ${part('hour')}:${part('minute')} ${part('dayPeriod').toLowerCase()}`;
}
