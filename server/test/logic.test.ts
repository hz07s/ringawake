import { readFileSync } from 'node:fs';
import { InviteSecret, PhoneEvent, TRANSITIONS, STATE_NAMES } from '@wake/contract';
import type { AlarmState } from '@wake/contract';
import { describe, expect, test } from 'vitest';
import { approvalMessage, verifyApproval } from '../src/approval.ts';
import { utf8 } from '../src/bytes.ts';
import { FOREVER, mayRing, widens } from '../src/permission.ts';
import type { GrantFacts } from '../src/permission.ts';
import { computeState, mergeEvents } from '../src/state.ts';
import type { Facts } from '../src/state.ts';
import { occurrences } from '../src/repeat.ts';
import { readSecret } from '../src/ticket.ts';
import { instantOf } from '../src/time.ts';
import { noticeTime } from '../src/rules.ts';
import { seeded } from './support.ts';

const read = <T>(name: string): T => JSON.parse(readFileSync(new URL(`../../contract/vectors/${name}.json`, import.meta.url), 'utf8')) as T;

interface StateCase {
  name: string;
  facts: { kind: 'now' | 'at'; status: Facts['status']; rev: number; at: number; expires_at: number };
  events: (Record<string, unknown> & { id?: string; n: number })[];
  checks: { now: number; state: AlarmState }[];
}

const eventsOf = (o: StateCase): PhoneEvent[] => o.events.map(({ id, ...e }, i) => {
  const seconds = Object.fromEntries(['scheduled_for', 'until', 'at'].filter((k) => k in e).map((k) => [k, Number(e[k]) * 1000]));
  return PhoneEvent.parse({ event_id: id ?? `event-of-the-case-${i}`, alarm: '0'.repeat(32), rev: 1, at: 0, ...e, ...seconds });
});

test.each(read<{ cases: { name: string; text: string; kind: string | null; secret: string | null }[] }>('links').cases)('what is read from a link, a QR or a code: $name', ({ kind, secret }) => {
  // The clients take the secret out; the server must accept exactly that.
  if (secret === null) return;
  expect(readSecret(secret)?.kind).toBe(kind);
  expect(InviteSecret.safeParse({ secret }).success).toBe(true);
});

describe('repetition vectors', () => {
  interface Case { name: string; zone: string; date: string; local_time: string; weekdays: number[]; skip: string | null; until: string; after: string; next: string[]; more: boolean }
  test.each(read<{ cases: Case[] }>('repeat').cases)('$name', ({ zone, until, after, next, more, ...r }) => {
    const found = occurrences({ ...r, until: Date.parse(until) }, zone, Date.parse(after)).map(({ at }) => new Date(at).toISOString().replace('.000', ''));
    expect(found.slice(0, next.length)).toEqual(next);
    expect(found.length > next.length).toBe(more);
  });
});

describe('state vectors, in any order and with repeats', () => {
  const { cases } = read<{ cases: StateCase[] }>('states');
  const random = seeded(7);
  test.each(cases)('$name', (o) => {
    const events = eventsOf(o);
    const facts: Facts = { ...o.facts, at: o.facts.at * 1000, expires_at: o.facts.expires_at * 1000 };
    for (const { now, state } of o.checks) {
      for (let round = 0; round < 30; round++) {
        const bag = [...events, ...events.filter(() => random() < 0.5)].map((e) => ({ e, r: random() })).sort((a, b) => a.r - b.r).map(({ e }) => e);
        expect(computeState(facts, bag, now * 1000).state, `at ${now}`).toBe(state);
        // Also arriving in pieces, as they are stored.
        const cut = Math.floor(random() * bag.length);
        expect(computeState(facts, mergeEvents(mergeEvents([], bag.slice(0, cut)), bag.slice(cut)), now * 1000).state).toBe(state);
      }
    }
  });

  test('it changes by itself exactly when it says', () => {
    for (const o of cases) {
      const events = eventsOf(o);
      const facts: Facts = { ...o.facts, at: o.facts.at * 1000, expires_at: o.facts.expires_at * 1000 };
      let now = 0;
      for (let step = 0; step < 10; step++) {
        const { state, next } = computeState(facts, events, now);
        if (next === null) break;
        expect(next).toBeGreaterThan(now);
        expect(computeState(facts, events, next - 1).state, o.name).toBe(state);
        const after = computeState(facts, events, next).state;
        if (after !== state) expect(TRANSITIONS[state], `${o.name}: ${state}`).toContain(after);
        now = next;
      }
    }
  });

  test('the table of transitions only names states that exist', () => {
    expect(Object.keys(TRANSITIONS).sort()).toEqual([...STATE_NAMES].sort());
    expect(Object.values(TRANSITIONS).flat().every((s) => STATE_NAMES.includes(s))).toBe(true);
  });
});

test.each(read<{ cases: { name: string; zone: string; date: string; local_time: string; instant: string }[] }>('zones').cases)('zone: $name', (o) => {
  expect(new Date(instantOf(o.date, o.local_time, o.zone)).toISOString()).toBe(new Date(o.instant).toISOString());
});

describe('permission vectors (S5, S6)', () => {
  type G = Record<string, unknown> | null;
  const { defaults, cases } = read<{ defaults: { kind: 'now' | 'at'; zone: string; accepted: boolean; grant: G }; cases: { name: string; at: string; result: string; grant?: G; kind?: 'now' | 'at'; zone?: string; accepted?: boolean }[] }>('permission');
  const instant = (value: unknown, none: number) => (value === null ? none : value === 'forever' ? FOREVER : Date.parse(String(value)));
  test.each(cases)('$name', (o) => {
    const g = o.grant === null ? null : { ...defaults.grant, ...o.grant };
    const facts = g && ({ ...g, expires_at: instant(g.expires_at, FOREVER), paused_until: instant(g.paused_until, 0), all_paused_until: instant(g.all_paused_until, 0) } as unknown as GrantFacts);
    expect(mayRing(facts, { kind: o.kind ?? defaults.kind, at: Date.parse(o.at), accepted: o.accepted ?? defaults.accepted }, o.zone ?? defaults.zone)).toBe(o.result);
  });
});

test('approval vector: a signature made by Java or Node is accepted, and any change breaks it', async () => {
  const v = read<Record<'person' | 'device' | 'nonce' | 'method' | 'path' | 'body' | 'message' | 'public_key' | 'signature_der', string>>('approval');
  expect(await approvalMessage({ ...v, body: utf8(v.body) })).toBe(v.message);
  const der = Uint8Array.from(Buffer.from(v.signature_der, 'base64'));
  expect(await verifyApproval(v.public_key, v.message, der)).toBe(true);
  expect(await verifyApproval(v.public_key, v.message.replace('PUT', 'POST'), der)).toBe(false);
  expect(await verifyApproval(v.public_key, v.message, der.with(12, der[12]! ^ 1))).toBe(false);
});

test('allowing more is recognised in each field (S3)', () => {
  const base = { mode: 'allow', wake_now: true, start_min: 300, end_min: 1320, now_per_day: 3, alarms_per_day: 3, allow_text: true, speak_text: false, lasts: 'idle_90d' } as const;
  const same = { old: 100, next: 100 };
  expect(widens(base, base, same)).toBe(false);
  expect(widens(null, base, same)).toBe(true);
  expect(widens(base, base, { old: 100, next: 101 })).toBe(true);
  for (const less of [{ mode: 'ask' }, { wake_now: false }, { start_min: 301 }, { end_min: 1319 }, { now_per_day: 2 }, { alarms_per_day: 0 }, { allow_text: false }] as const) {
    expect(widens(base, { ...base, ...less }, same), JSON.stringify(less)).toBe(false);
    expect(widens({ ...base, ...less }, base, same), JSON.stringify(less)).toBe(true);
  }
  expect(widens(base, { ...base, speak_text: true }, same)).toBe(true);
  // Moving the window is also allowing more, even if it is not longer.
  expect(widens(base, { ...base, start_min: 240, end_min: 1200 }, same)).toBe(true);
});

test('when to tell that an alarm will not ring (D16)', () => {
  const zone = 'America/Lima';
  const at = (text: string) => Date.parse(`${text}-05:00`);
  expect(noticeTime(at('2026-12-31T07:00:00'), zone)).toBe(at('2026-12-30T21:00:00'));
  expect(noticeTime(at('2026-12-31T15:00:00'), zone)).toBe(at('2026-12-30T21:00:00'));
  // Two hours before is earlier than 21:00 only just after midnight... and 21:00 of the evening before still wins.
  expect(noticeTime(at('2026-12-31T00:30:00'), zone)).toBe(at('2026-12-30T21:00:00'));
});
