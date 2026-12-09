import type { ParamMap, Params } from '@angular/router';
import type { Chip, Option } from 'ui';
import { w } from '../words/t';

export const LONGEST = 120;

export const SORTS = { match: w('Best match'), price: w('Lowest price'), fast: w('Fastest delivery'), origin: w('Country of origin') };
export type Sort = keyof typeof SORTS;

/** What a person asked for. All of it stands in the address of the page, so it can be shared and "Back" works. */
export interface Asked {
  /** What was typed or said. */
  readonly q: string;
  /** Filters that were picked, for example "colour:red". */
  readonly with: readonly string[];
  /** Chips of the typed words that were taken away. */
  readonly without: readonly string[];
  /** The spelling is not to be repaired. */
  readonly exact: boolean;
  readonly sort: Sort;
}

export const NOTHING: Asked = { q: '', with: [], without: [], exact: false, sort: 'match' };

/** A sentence without the spaces that do not matter. */
export const tidy = (words: string) => words.trim().replace(/\s+/g, ' ').slice(0, LONGEST);

export function asked(params: ParamMap): Asked {
  const sort = params.get('sort') ?? '';
  return {
    q: tidy(params.get('q') ?? ''),
    with: params.getAll('with'),
    without: params.getAll('without'),
    exact: params.has('exact'),
    sort: Object.hasOwn(SORTS, sort) ? (sort as Sort) : 'match',
  };
}

/** How it stands in the address. What was not asked for is left out. */
export function address({ q, with: picked, without, exact, sort }: Asked): Params {
  return {
    q: q || null,
    with: picked.length ? picked : null,
    without: without.length ? without : null,
    exact: exact ? 1 : null,
    sort: sort === 'match' ? null : sort,
  };
}

/** True when something was said or picked. */
export const narrowed = ({ q, with: picked }: Asked) => !!q || picked.length > 0;

/** True when there is something that can be taken back. */
export const searching = (a: Asked) => narrowed(a) || a.sort !== 'match';

/** Another sentence. What was picked stays, what belonged to the old words goes. */
export const say = (a: Asked, q: string): Asked => ({ ...a, q, without: [], exact: false });

/** A chip is taken away. */
export function less(a: Asked, { key, word }: Pick<Chip, 'key' | 'word'>): Asked {
  return word ? { ...a, without: [...a.without, key] } : { ...a, with: a.with.filter((k) => k !== key) };
}

const isPrice = (key: string) => key.startsWith('price:');

/** An option of a filter is switched on or off. Of the prices only one can be on. */
export function pick(a: Asked, { key, on }: Pick<Option, 'key' | 'on'>): Asked {
  if (on) return less(a, { key, word: !a.with.includes(key) });
  if (a.without.includes(key)) return { ...a, without: a.without.filter((k) => k !== key) };
  return { ...a, with: [...a.with.filter((k) => !(isPrice(key) && isPrice(k))), key] };
}

/** Whether an option is on. Says so from the tap on, before the answer of the server has come. */
export function isOn({ key, on }: Pick<Option, 'key' | 'on'>, answered: Asked, wanted: Asked): boolean {
  if (answered === wanted) return on;
  if (wanted.with.includes(key)) return true;
  if (wanted.without.includes(key) || answered.with.includes(key)) return false;
  if (answered.without.includes(key)) return true;
  return on && !(isPrice(key) && wanted.with.some(isPrice));
}
