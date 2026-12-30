/** What to show of the alarms I set. The state comes from the server: here it is only put into words and in order. */
import { LIMITS, MAY_RING_AGAIN, isFinished } from '@wake/contract';
import type { AlarmState, Link, Outgoing, Terms } from '@wake/contract';
import { addDays, inSchedule, localTime, toMinutes, weekdayOf } from './time.ts';

export type Tone = 'plain' | 'accent' | 'ok' | 'warn' | 'bad';

const TONES: Record<AlarmState, Tone> = {
  sent: 'plain', awaiting_approval: 'warn', stored: 'ok', ringing: 'accent', paused_between_rounds: 'warn', stopped: 'warn', awake: 'ok', no_answer: 'bad', late: 'bad',
  not_delivered: 'bad', unconfirmed: 'bad', not_rung: 'bad', cancel_pending: 'warn', cancelled: 'plain', unavailable: 'plain',
};
export const toneOf = (state: AlarmState): Tone => TONES[state];

/** «Llámale»: where to find the number is said next to it (D31). */
export const asksToCall = (state: AlarmState): boolean => state === 'no_answer' || state === 'late' || state === 'unconfirmed' || state === 'not_rung';

/** One that repeats is over only when it was cancelled or its 30 days passed (D50): "unavailable" can come back. */
export const isOver = (a: Outgoing, now: number): boolean =>
  a.repeat ? a.state === 'cancelled' || a.state === 'not_delivered' || now >= a.repeat.until : isFinished(a.state);

export function canCancel(a: Outgoing, now: number): boolean {
  if (a.state === 'cancel_pending' || a.state === 'cancelled') return false;
  if (a.repeat) return !isOver(a, now);
  // It could ring again (D46).
  return !isFinished(a.state) || (MAY_RING_AGAIN.includes(a.state) && now < a.at + LIMITS.startWindowMs + LIMITS.longestRingMs);
}

/** One that repeats and was accepted is replaced, not edited. */
export const canEdit = (a: Outgoing, now: number): boolean =>
  a.kind === 'at' && (a.repeat ? a.state === 'awaiting_approval' : now < a.at && (a.state === 'sent' || a.state === 'stored' || a.state === 'awaiting_approval'));

export type StepName = 'sent' | 'stored' | 'ringing' | 'stopped' | 'awake';
export interface Step { name: StepName; status: 'done' | 'current' | 'pending' }
const STEPS: StepName[] = ['sent', 'stored', 'ringing', 'stopped', 'awake'];
const REACHED: Partial<Record<AlarmState, number>> = { sent: 0, late: 0, stored: 1, ringing: 2, paused_between_rounds: 2, no_answer: 2, stopped: 3, awake: 4 };

/** How far it got, or null where the path was cut: there the only truth is the text of the state. */
export function stepsOf(state: AlarmState): Step[] | null {
  const reached = REACHED[state];
  if (reached === undefined) return null;
  return STEPS.map((name, i) => ({ name, status: i < reached || (i === reached && state === 'awake') ? 'done' : i === reached ? 'current' : 'pending' }));
}

/** What needs to be looked at goes first. */
const URGENCY: AlarmState[] = ['late', 'no_answer', 'not_rung', 'unconfirmed', 'not_delivered', 'ringing', 'paused_between_rounds', 'cancel_pending', 'stopped', 'unavailable', 'awaiting_approval', 'sent', 'stored', 'awake', 'cancelled'];

/** The same alarm for several people is a single row while it says the same. */
export interface Row { key: string; alarms: Outgoing[]; first: Outgoing; state: AlarmState; same: number }

export function rowsOf(alarms: readonly Outgoing[]): Row[] {
  const groups = new Map<string, Outgoing[]>();
  for (const a of alarms) {
    const key = a.group ? `${a.group} ${a.date} ${a.local_time}` : a.alarm;
    groups.set(key, [...(groups.get(key) ?? []), a]);
  }
  return [...groups].map(([key, members]) => {
    const state = URGENCY.find((s) => members.some((a) => a.state === s))!;
    return { key, alarms: members, first: members[0]!, state, same: members.filter((a) => a.state === state).length };
  });
}

export interface Sections { now: Row[]; next: Row[]; done: Row[] }
/** `now`: happening. `next`: for later. `done`: results, which the server hides after 2 hours (D15). */
export function sectionsOf(alarms: readonly Outgoing[], now: number): Sections {
  const over = alarms.filter((a) => isOver(a, now));
  const alive = alarms.filter((a) => !isOver(a, now));
  const later = (a: Outgoing) => a.kind === 'at' && (a.repeat !== null || now < a.at);
  const by = (rows: Row[], sign: number) => rows.sort((a, b) => sign * (a.first.at - b.first.at));
  return { now: by(rowsOf(alive.filter((a) => !later(a))), -1), next: by(rowsOf(alive.filter(later)), 1), done: by(rowsOf(over), -1) };
}

/** The "wake now" of this person that is still going on. */
export const wakingNow = (alarms: readonly Outgoing[], person: string): Outgoing | undefined => alarms.find((a) => a.kind === 'now' && a.to === person && !isFinished(a.state));

export type CanWake = 'now' | 'ask' | 'none';
/** What the conditions of a friend allow. */
export const canWake = (terms: Terms | null): CanWake => (!terms ? 'none' : terms.mode === 'allow' && terms.wake_now ? 'now' : 'ask');
/** First the ones that can be woken up with a single button. */
export const wakeable = (links: readonly Link[]): Link[] =>
  links.filter((l) => l.state === 'active' && l.they_allow !== null).sort((a, b) => Number(canWake(a.they_allow) === 'ask') - Number(canWake(b.they_allow) === 'ask') || a.name.localeCompare(b.name, 'es'));

// ---------- Before sending ----------

export type Expectation =
  | { kind: 'rings' | 'outside' | 'asks' | 'repeats' | 'no_permission' }
  | { kind: 'day_full' | 'too_many' | 'no_text'; limit?: number }
  | { kind: 'too_close'; time: string };

export interface Draft { date: string; time: string; weekdays: readonly number[]; hasText: boolean }

/**
 * What will happen with this alarm for this person, with what both can already see (S18). The server decides: this only avoids
 * surprises, so nothing here prevents trying. `mine`: the others that I already set for them.
 */
export function expect(terms: Terms | null, draft: Draft, mine: readonly Outgoing[]): Expectation[] {
  if (!terms) return [{ kind: 'no_permission' }];
  const found: Expectation[] = [];
  if (draft.weekdays.length > 0) found.push({ kind: 'repeats' });
  else if (terms.mode === 'ask') found.push({ kind: 'asks' });
  else found.push({ kind: inSchedule(toMinutes(draft.time), terms.start_min, terms.end_min) ? 'rings' : 'outside' });

  const alive = mine.filter((a) => a.kind === 'at' && (a.repeat ? a.state !== 'cancelled' && a.state !== 'not_delivered' : !isFinished(a.state)));
  // Each day of the ones that repeat counts too.
  const days = draft.weekdays.length === 0 ? [draft.date] : Array.from({ length: 30 }, (_, i) => addDays(draft.date, i)).filter((d) => draft.weekdays.includes(weekdayOf(d)));
  const sameDay = days.map((day) => alive.filter((a) => (a.repeat ? day >= a.date! && Date.parse(day) < a.repeat.until && a.repeat.weekdays.includes(weekdayOf(day)) : a.date === day)));
  if (sameDay.some((day) => day.length >= terms.alarms_per_day)) found.push({ kind: 'day_full', limit: terms.alarms_per_day });
  else if (alive.length >= LIMITS.pendingPerPerson) found.push({ kind: 'too_many', limit: LIMITS.pendingPerPerson });
  const near = sameDay.flat().find((a) => Math.abs(toMinutes(a.local_time!) - toMinutes(draft.time)) * 60_000 < LIMITS.alarmGapMs);
  if (near) found.push({ kind: 'too_close', time: near.local_time! });
  if (draft.hasText && !terms.allow_text) found.push({ kind: 'no_text' });
  return found;
}

/** An alarm for my own phone set from here: at night it has to be accepted there. */
export const OWN_TERMS: Terms = { mode: 'allow', wake_now: false, start_min: 300, end_min: 1320, now_per_day: 0, alarms_per_day: LIMITS.pendingPerPerson, allow_text: true };

/** With my clock, because theirs is not known. Only to warn. */
export const probablyOutside = (terms: Terms, now: number, zone: string): boolean => !inSchedule(toMinutes(localTime(now, zone)), terms.start_min, terms.end_min);
