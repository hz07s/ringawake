/** Local dates and hours, without a library: Intl knows the zones in Node and in Workers. */
const DAY = 86_400_000;
const formats = new Map<string, Intl.DateTimeFormat>();

function format(zone: string): Intl.DateTimeFormat {
  let found = formats.get(zone);
  if (!found) {
    found = new Intl.DateTimeFormat('en-US', {
      timeZone: zone, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
    });
    formats.set(zone, found);
  }
  return found;
}

export function zoneExists(zone: string): boolean {
  try {
    format(zone);
    return true;
  } catch {
    return false;
  }
}

/** What the clock on the wall shows, as if it were UTC. */
function wall(instant: number, zone: string): number {
  const p: Record<string, number> = {};
  for (const { type, value } of format(zone).formatToParts(instant)) p[type] = Number(value);
  return Date.UTC(p.year!, p.month! - 1, p.day!, p.hour!, p.minute!, p.second!);
}

export const localDate = (instant: number, zone: string): string => new Date(wall(instant, zone)).toISOString().slice(0, 10);

/** 0 to 1439. */
export const localMinute = (instant: number, zone: string): number => Math.floor((wall(instant, zone) % DAY) / 60_000);

export const dateExists = (date: string): boolean => {
  const time = Date.parse(`${date}T00:00:00Z`);
  return !Number.isNaN(time) && new Date(time).toISOString().startsWith(date);
};

export const addDays = (date: string, days: number): string => new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY).toISOString().slice(0, 10);

/** An hour that does not exist gives the first valid instant after the gap; a repeated one, the first. */
export function instantOf(date: string, time: string, zone: string): number {
  const target = Date.parse(`${date}T${time}:00Z`);
  const offset = (instant: number) => wall(instant, zone) - instant;
  const [before, after] = [offset(target - DAY), offset(target + DAY)];
  // The larger offset gives the earlier instant.
  for (const candidate of [target - Math.max(before, after), target - Math.min(before, after)]) {
    if (wall(candidate, zone) === target) return candidate;
  }
  // Inside the gap: look for the instant at which the offset changes.
  let low = target - DAY;
  let high = target + DAY;
  while (high - low > 60_000) {
    const middle = low + Math.floor((high - low) / 120_000) * 60_000;
    if (offset(middle) === before) low = middle;
    else high = middle;
  }
  return high;
}
