/** The shop works on Indian time, wherever the computer of the person happens to be. */
const FORMAT = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

/** A moment from the server, for example "2 Dec 2026, 3:45 pm". */
export const when = (iso: string): string => FORMAT.format(new Date(iso));
