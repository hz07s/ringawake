import { LIMITS } from '@wake/contract';
import { addDays, instantOf, localDate } from './time.ts';

/**
 * When to tell whoever set an alarm that it will not ring (D16): at 21:00 of the evening before or 2 hours before,
 * whichever comes first, on their own clock.
 */
export function noticeTime(at: number, zone: string): number {
  const evening = instantOf(addDays(localDate(at, zone), -1), '21:00', zone);
  return Math.min(evening, at - 2 * 3_600_000);
}

/**
 * When whoever set one that repeats is told that it will no longer ring, or that it will again (D50), unless whoever receives
 * chose "at once" (D57). Not at the moment it is decided: just after ringing, it would tell the result of that day. At the next 21:00 of whoever receives, or 2 hours before
 * the next time, whichever comes first.
 */
export function announceTime(now: number, next: number | null, zone: string): number {
  const today = localDate(now, zone);
  const tonight = instantOf(today, '21:00', zone);
  const evening = tonight > now ? tonight : instantOf(addDays(today, 1), '21:00', zone);
  return Math.max(now, Math.min(evening, next === null ? Infinity : next - 2 * 3_600_000));
}

/** Resending while the phone does not confirm. Milliseconds since the first time. */
const URGENT = [10_000, 25_000, 45_000, 90_000, 180_000, 300_000, 480_000];
const CALM = [60_000, 600_000, 3_600_000, 6 * 3_600_000, 24 * 3_600_000];

/** The next attempt, or null. `at` alarms also try again shortly before their time. */
export function nextPush(kind: 'now' | 'at', sentAt: number, at: number, expires: number, now: number): number | null {
  const urgent = kind === 'now' || at - sentAt < 3_600_000;
  const times = [...(urgent ? URGENT : CALM).map((t) => sentAt + t), ...(kind === 'at' ? [at - 1_800_000, at - 300_000, at - 60_000] : [])];
  const next = times.filter((t) => t > now && t < expires).sort((a, b) => a - b)[0];
  return next ?? null;
}

/** Removes what is not text to read: control characters and direction overrides. Not HTML, which is just text here (S37). */
export const clean = (text: string): string =>
  text.replace(/[\u0000-\u001f\u007f-\u009f\u2028\u2029]+/g, ' ').replace(/[\u200e\u200f\u202a-\u202e\u2066-\u2069\ufeff]/g, '').trim();

export const DAY_MS = LIMITS.resultDeletedMs;
