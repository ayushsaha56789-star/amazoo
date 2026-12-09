import { fill, type OrderLine } from 'ui';

import { w } from '../words/t';

/** The shop delivers in India only, so its days are the days there, wherever the browser is. */
const INDIA = 'Asia/Kolkata';

/** "3 December", or "3 December 2025" for another year than this one. */
export function placedOn(at: string, now = new Date()): string {
  const day = new Date(at);
  const year = (d: Date) => new Intl.DateTimeFormat('en-IN', { year: 'numeric', timeZone: INDIA }).format(d);
  return new Intl.DateTimeFormat('en-IN', {
    day: 'numeric',
    month: 'long',
    ...(year(day) === year(now) ? {} : { year: 'numeric' }),
    timeZone: INDIA,
  }).format(day);
}

/** "4:35 pm", in India. */
export function timeOf(at: string): string {
  return new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit', timeZone: INDIA }).format(new Date(at));
}

/** Today, as the server writes a day: 2026-12-03. */
export function today(now = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-GB', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone: INDIA })
    .formatToParts(now)
    .reduce<Record<string, string>>((all, p) => ({ ...all, [p.type]: p.value }), {});
  return `${parts['year']}-${parts['month']}-${parts['day']}`;
}

/** "Thursday, 10 December", for a day as the server writes it: 2026-12-10. */
export function onDay(date: string): string {
  const [year, month, day] = date.split('-').map(Number);
  return new Intl.DateTimeFormat('en-IN', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' }).format(
    new Date(Date.UTC(year, month - 1, day)),
  );
}

/** "Arrives" while the day is still to come, and "Due" after it: nothing says yet whether it came. */
export function arrives(date: string, now = new Date()): 'Arrives' | 'Due' {
  return date >= today(now) ? 'Arrives' : 'Due';
}

/** How many things an order is for: two mugs are two. */
export function counted(lines: readonly OrderLine[]): number {
  return lines.reduce((n, l) => n + l.quantity, 0);
}

/** "Chai mug", "2 × Chai mug", or "Chai mug and 2 more", shown with | tx. */
export function things(lines: readonly OrderLine[]): string {
  const [first, ...rest] = lines;
  if (!first) return '';
  if (rest.length) return fill(w('{name} and {more} more'), { name: first.name, more: rest.length });
  return first.quantity > 1 ? `${first.quantity} × ${first.name}` : first.name;
}
