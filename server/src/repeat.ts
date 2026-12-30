/** Alarms that repeat on some days of the week (D50). The phone does this same calculation (contract/vectors/repeat.json). */
import { addDays, instantOf, localDate } from './time.ts';

export interface Repetition {
  /** The first local day that counts. It does not have to be one of `weekdays`. */
  date: string;
  local_time: string;
  /** 1 = Monday, 7 = Sunday. */
  weekdays: readonly number[];
  /** Nothing rings from this instant on. */
  until: number;
  /** A local day that does not ring. */
  skip: string | null;
}
export interface Occurrence { date: string; at: number }

export const weekdayOf = (date: string): number => new Date(`${date}T00:00:00Z`).getUTCDay() || 7;

/** Every time it rings after `after`, in order. The wall clock rules: with a change of hour the instant moves, not the time. */
export function occurrences(r: Repetition, zone: string, after: number): Occurrence[] {
  const found: Occurrence[] = [];
  const today = localDate(after, zone);
  for (let date = r.date > today ? r.date : today; ; date = addDays(date, 1)) {
    const at = instantOf(date, r.local_time, zone);
    if (at >= r.until) return found;
    if (at > after && date !== r.skip && r.weekdays.includes(weekdayOf(date))) found.push({ date, at });
  }
}
