import { LIMITS } from '@wake/contract';
import type { AlarmState, PhoneEvent } from '@wake/contract';

/** What the server knows about an alarm without asking the phone. */
export interface Facts {
  kind: 'now' | 'at';
  rev: number;
  /** For `at`, its time; for `now`, when it was created. */
  at: number;
  /** From here on the phone never starts it. */
  expires_at: number;
  /**
   * `awaiting`: proposed, needs to be accepted. `cancelling`: whoever set it cancelled it.
   * `withdrawn`: the permission is gone or it was declined.
   */
  status: 'awaiting' | 'active' | 'cancelling' | 'withdrawn';
}

export interface Computed {
  state: AlarmState;
  /** When it can change by itself. Null = only with a new event. */
  next: number | null;
}

/**
 * On one phone `rev` and `n` only go up. `rev` goes first because another phone starts counting again, and then the alarm
 * gets a new `rev`. With both equal, which only a broken phone sends, the result must not depend on the order of arrival either.
 */
const RANK = ['stored', 'ringing', 'round_ended', 'no_answer', 'not_rung', 'refused', 'cancelled', 'stopped', 'awake'];
const order = (a: PhoneEvent, b: PhoneEvent): number => a.rev - b.rev || a.n - b.n || RANK.indexOf(a.type) - RANK.indexOf(b.type) || (a.event_id < b.event_id ? -1 : 1);
const later = (a: PhoneEvent, b: PhoneEvent): PhoneEvent => (order(a, b) > 0 ? a : b);
export const latest = (events: readonly PhoneEvent[]): PhoneEvent | null => (events.length > 0 ? events.reduce(later) : null);
/** The most that a phone can say about the future. More would keep a state alive without proof. */
const LONGEST_MS = 2 * 3_600_000;
const TRAVEL_MS = 26 * 3_600_000;

/**
 * The state is computed, never overwritten: the same set of events gives the same result in any order and with
 * repeats. Every state that is not `inferred` in the contract comes from an event in `events`.
 */
export function computeState(facts: Facts, events: readonly PhoneEvent[], now: number): Computed {
  const only = (state: AlarmState, next: number | null = null): Computed => ({ state, next });
  if (facts.status === 'withdrawn') return only('unavailable');
  if (facts.status === 'awaiting') return now < facts.at ? only('awaiting_approval', facts.at) : only('unavailable');

  // Cancelled, also after "stopped" (D46): until the phone confirms it, it can ring again.
  const over = facts.expires_at + LIMITS.longestRingMs;
  const pending = (otherwise: AlarmState) => (facts.status === 'cancelling' && now < over ? only('cancel_pending', over) : only(otherwise));

  const last = latest(events);
  if (last && last.type !== 'stored') {
    if (last.type === 'ringing' || last.type === 'round_ended') {
      const silent = Math.min(last.until, facts.expires_at + LONGEST_MS) + LIMITS.silenceMs;
      return now < silent ? only(last.type === 'ringing' ? 'ringing' : 'paused_between_rounds', silent) : pending('unconfirmed');
    }
    // After an edit, how the old version ended says nothing about the new one, until its time comes.
    if (last.rev >= facts.rev || (now >= facts.at && last.type !== 'cancelled')) {
      switch (last.type) {
        case 'cancelled': return only(facts.status === 'cancelling' ? 'cancelled' : 'unavailable');
        case 'refused': return only(last.reason === 'expired' ? 'not_delivered' : 'unavailable');
        case 'stopped': return pending('stopped');
        default: return only(last.type);
      }
    }
  }

  const kept = events.some((e) => e.type === 'stored');
  const ended = () => only(kept ? 'unconfirmed' : 'not_delivered');
  // The phone had it: it may be ringing without having been able to say so.
  if (facts.status === 'cancelling' && kept) return pending('unconfirmed');
  if (facts.status === 'cancelling') return now < facts.expires_at ? only('cancel_pending', facts.expires_at) : ended();

  if (last?.type === 'stored' && last.rev >= facts.rev) {
    const planned = Math.min(Math.max(last.scheduled_for, facts.at - TRAVEL_MS), facts.at + TRAVEL_MS);
    // "Wake now" never starts after it expires, whatever the phone says.
    const silent = (facts.kind === 'now' ? Math.min(Math.max(planned, facts.at), facts.expires_at) : planned) + LIMITS.silenceMs;
    return now < silent ? only('stored', silent) : only('unconfirmed');
  }
  const alert = facts.kind === 'now' ? facts.at + LIMITS.silenceMs : facts.at;
  if (now < alert) return only('sent', alert);
  return now < facts.expires_at ? only('late', facts.expires_at) : ended();
}

/** Without repeats. The first copy stays; a different one with the same id does not replace it. */
export function mergeEvents(known: readonly PhoneEvent[], arrived: readonly PhoneEvent[]): PhoneEvent[] {
  const ids = new Set(known.map((e) => e.event_id));
  const fresh = arrived.filter((e) => !ids.has(e.event_id) && ids.add(e.event_id));
  return fresh.length === 0 ? (known as PhoneEvent[]) : [...known, ...fresh];
}

/** Without room for all, the old repeats of "stored" go first: they decide nothing. What happened last is never the one that is lost. */
export function trimEvents(events: readonly PhoneEvent[], most: number): PhoneEvent[] {
  if (events.length <= most) return events as PhoneEvent[];
  const sorted = events.toSorted(order);
  const kept = sorted.findLast((e) => e.type === 'stored');
  const spare = new Set(sorted.filter((e) => e.type === 'stored' && e !== kept).slice(0, events.length - most));
  return sorted.filter((e) => !spare.has(e)).slice(-most);
}
