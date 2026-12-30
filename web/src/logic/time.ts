/** Dates and hours to show. The present always arrives as a parameter. */
const DAY = 86_400_000;
export type Clock = 24 | 12;

const part = (instant: number, zone: string, options: Intl.DateTimeFormatOptions): string => new Intl.DateTimeFormat('en-CA', { timeZone: zone, ...options }).format(instant);
/** `2026-12-30` */
export const localDate = (instant: number, zone: string): string => part(instant, zone, { year: 'numeric', month: '2-digit', day: '2-digit' });
/** `06:30` */
export const localTime = (instant: number, zone: string): string => part(instant, zone, { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });

export const addDays = (date: string, days: number): string => new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY).toISOString().slice(0, 10);
/** 1 = Monday, 7 = Sunday. */
export const weekdayOf = (date: string): number => new Date(`${date}T00:00:00Z`).getUTCDay() || 7;

export const toMinutes = (time: string): number => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
/** 1440 is the end of the day, which is not the same as its beginning. */
export const fromMinutes = (minutes: number): string => `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;

export function showTime(time: string, clock: Clock): string {
  if (clock === 24) return time;
  const hour = Number(time.slice(0, 2));
  return `${hour % 12 || 12}:${time.slice(3, 5)} ${hour % 24 < 12 ? 'a. m.' : 'p. m.'}`;
}
export const showInstant = (instant: number, zone: string, clock: Clock): string => showTime(localTime(instant, zone), clock);

const utc = (date: string, options: Intl.DateTimeFormatOptions): string => new Intl.DateTimeFormat('es', { timeZone: 'UTC', ...options }).format(Date.parse(`${date}T00:00:00Z`));

/** «Hoy», «Mañana», «Jueves 31», «Lunes 11 de enero». */
export function showDay(date: string, today: string): string {
  if (date === today) return 'Hoy';
  if (date === addDays(today, 1)) return 'Mañana';
  if (date === addDays(today, -1)) return 'Ayer';
  const text = utc(date, date.slice(0, 7) === today.slice(0, 7) ? { weekday: 'long', day: 'numeric' } : { weekday: 'long', day: 'numeric', month: 'long' }).replace(',', '');
  return text[0]!.toUpperCase() + text.slice(1);
}

/** «7 h 42 min», «3 días». Rounded up, so that it never says zero before its time. */
export function showSpan(ms: number): string {
  const minutes = Math.max(1, Math.ceil(ms / 60_000));
  if (minutes < 60) return `${minutes} min`;
  if (minutes < 1440) return minutes % 60 ? `${Math.floor(minutes / 60)} h ${minutes % 60} min` : `${minutes / 60} h`;
  const days = Math.round(minutes / 1440);
  return days === 1 ? '1 día' : `${days} días`;
}

const SHORT = ['lun', 'mar', 'mié', 'jue', 'vie', 'sáb', 'dom'];
/** «Todos los días», «Lun a vie», «Lun, mié y vie». */
export function showWeekdays(days: readonly number[]): string {
  if (days.length === 7) return 'Todos los días';
  const names = days.map((d) => SHORT[d - 1]!);
  const row = days.length > 2 && days.every((d, i) => i === 0 || d === days[i - 1]! + 1);
  const text = row ? `${names[0]} a ${names.at(-1)}` : list(names);
  return text[0]!.toUpperCase() + text.slice(1);
}

export const list = (names: readonly string[]): string => new Intl.ListFormat('es', { type: 'conjunction' }).format(names);

/** The next day on which the clock shows that hour, for whoever does not choose a day. */
export function nextDate(time: string, now: number, zone: string): string {
  const today = localDate(now, zone);
  return time > localTime(now, zone) ? today : addDays(today, 1);
}

/** The first day that counts, if it repeats. */
export function firstOf(weekdays: readonly number[], from: string): string {
  for (let i = 0; i < 7; i++) if (weekdays.includes(weekdayOf(addDays(from, i)))) return addDays(from, i);
  return from;
}

/** The next local day that it rings, whether it is skipped or not. `date`: the first that counts. */
export function nextDay(r: { date: string; local_time: string; weekdays: readonly number[] }, now: number, zone: string): string {
  const today = nextDate(r.local_time, now, zone);
  return firstOf(r.weekdays, r.date > today ? r.date : today);
}

/** «Hasta mañana»: the first 05:00 that is 4 hours away or more (D53). */
export function untilMorning(now: number, zone: string): number {
  const start = Math.ceil((now + 4 * 3_600_000) / 60_000) * 60_000;
  const left = (instant: number) => (toMinutes('05:00') - toMinutes(localTime(instant, zone)) + 1440) % 1440;
  const found = start + left(start) * 60_000;
  // The hour changed in between.
  const off = left(found);
  return found + (off > 720 ? off - 1440 : off) * 60_000;
}

/** «en 40 segundos», «hoy a las 19:00». */
export function showWhen(seconds: number, now: number, zone: string, clock: Clock): string {
  if (seconds < 90) return `en ${Math.max(1, Math.ceil(seconds))} segundos`;
  const at = Math.ceil((now + seconds * 1000) / 60_000) * 60_000;
  return `${showDay(localDate(at, zone), localDate(now, zone)).toLowerCase()} a las ${showInstant(at, zone, clock)}`;
}

/** From `start`, included, to `end`, excluded. If start > end it crosses midnight. */
export const inSchedule = (minute: number, start: number, end: number): boolean => (start < end ? minute >= start && minute < end : minute >= start || minute < end);
