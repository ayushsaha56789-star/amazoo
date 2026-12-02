/** "249.00" as 24900 paise, so two amounts can be compared and taken apart without rounding. */
export function paise(amount: string): number {
  const [whole, rest = ''] = amount.split('.');
  return Number(whole) * 100 + Number(rest.padEnd(2, '0').slice(0, 2));
}

/** 24900 paise as "249.00", the way the server writes amounts. */
export function text(paise: number): string {
  return `${Math.floor(paise / 100)}.${String(paise % 100).padStart(2, '0')}`;
}
