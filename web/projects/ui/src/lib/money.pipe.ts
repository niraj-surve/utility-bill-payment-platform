import { Pipe, PipeTransform } from '@angular/core';

/**
 * Formats the API's money strings as Indian rupees: "184500.00" becomes "₹1,84,500.00".
 *
 * It works on the text only and never turns the amount into a JavaScript number, because
 * floating point cannot hold most decimal amounts exactly (0.1 + 0.2 is not 0.3). This is the
 * one place in both apps that formats money (UI/UX Design: Money).
 *
 * Indian grouping: the last three digits form one group, then groups of two (lakh, crore).
 */
@Pipe({ name: 'money' })
export class MoneyPipe implements PipeTransform {
  transform(amount: string | null | undefined): string {
    return formatRupees(amount);
  }
}

const MONEY = /^(-?)(\d+)\.(\d{2})$/;

export function formatRupees(amount: string | null | undefined): string {
  const match = amount ? MONEY.exec(amount) : null;
  if (!match) {
    return '—';
  }
  const [, sign, rupees, paise] = match;
  const digits = rupees.replace(/^0+(?=\d)/, '');
  const lastThree = digits.slice(-3);
  const rest = digits.slice(0, -3);
  const grouped = rest ? rest.replace(/\B(?=(\d{2})+$)/g, ',') + ',' + lastThree : lastThree;
  return `${sign}₹${grouped}.${paise}`;
}
