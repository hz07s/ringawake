import { STATE_NAMES } from '@wake/contract';
import type { AlarmState, Outgoing, Terms } from '@wake/contract';
import { readFileSync } from 'node:fs';
import { describe, expect, test } from 'vitest';
import { canCancel, canEdit, canWake, expect as expectFor, isOver, rowsOf, sectionsOf, stepsOf } from '../src/logic/alarms.ts';
import { EMPTY, forget, readBook, rename, saveGroup } from '../src/logic/book.ts';
import { PALETTE, colorOf, share } from '../src/logic/colors.ts';
import { cut, inviteUrl, lengthOf, readSecret } from '../src/logic/secret.ts';
import { firstOf, inSchedule, localDate, localTime, nextDate, nextDay, showDay, showSpan, showTime, showWeekdays, showWhen, untilMorning } from '../src/logic/time.ts';
import { DETAIL, STATE } from '../src/texts.ts';

const LIMA = 'America/Lima';
const NOW = Date.parse('2026-12-29T12:00:00Z'); // 07:00 in Lima
const MINUTE = 60_000;
let count = 0;
const alarm = (o: Partial<Outgoing> = {}): Outgoing => ({
  alarm: String(++count).padStart(32, '0'), group: null, to: 'a'.repeat(32), kind: 'at', rev: 1, date: '2026-12-30', local_time: '06:30', at: NOW + 23.5 * 60 * MINUTE, has_text: false, state: 'stored', repeat: null, ...o,
});
const TERMS: Terms = { mode: 'allow', wake_now: true, start_min: 300, end_min: 1320, now_per_day: 3, alarms_per_day: 3, allow_text: true };

describe('texts', () => {
  // The table of docs/decisiones.md is the only valid list: if somebody changes a word there, this fails.
  test('the states say exactly what the decisions say', () => {
    const rows = readFileSync(new URL('../../docs/decisiones.md', import.meta.url), 'utf8').matchAll(/^\| `(\w+)`(?: \(S\))? \| (.+?) \|$/gm);
    const decided = Object.fromEntries([...rows].map(([, state, text]) => [state!, text!.replace(/ \((al minuto|sin decir).*$/, '')]));
    expect(Object.keys(decided).sort()).toEqual([...STATE_NAMES].sort());
    expect(STATE).toEqual(decided);
  });
  test('under "La apagó" nothing says that the phone will ask again (D29)', () => {
    expect(DETAIL.any.stopped).not.toMatch(/vuelv|volver|pregunt|sonar/i);
  });
});

describe('time', () => {
  test('the present in another zone', () => {
    expect([localDate(NOW, LIMA), localTime(NOW, LIMA)]).toEqual(['2026-12-29', '07:00']);
    expect([localDate(NOW, 'Asia/Tokyo'), localTime(NOW + 3 * 60 * MINUTE, 'Asia/Tokyo')]).toEqual(['2026-12-29', '00:00']);
  });
  test('without choosing a day it is the next time the clock shows that hour', () => {
    expect(nextDate('07:01', NOW, LIMA)).toBe('2026-12-29');
    expect(nextDate('07:00', NOW, LIMA)).toBe('2026-12-30');
    expect(nextDate('06:30', NOW, LIMA)).toBe('2026-12-30');
  });
  test('days', () => {
    expect(['2026-12-28', '2026-12-29', '2026-12-30', '2026-12-31', '2027-01-04'].map((d) => showDay(d, '2026-12-29'))).toEqual(['Ayer', 'Hoy', 'Mañana', 'Jueves 31', 'Lunes 4 de enero']);
  });
  test('clock of 12 hours', () => {
    expect(['00:05', '06:30', '12:00', '23:59', '24:00'].map((t) => showTime(t, 12))).toEqual(['12:05 a. m.', '6:30 a. m.', '12:00 p. m.', '11:59 p. m.', '12:00 a. m.']);
    expect(showTime('06:30', 24)).toBe('06:30');
  });
  test('spans never say zero', () => {
    expect([0, 59_000, 90 * MINUTE, 462 * MINUTE, 120 * MINUTE, 3 * 1440 * MINUTE].map(showSpan)).toEqual(['1 min', '1 min', '1 h 30 min', '7 h 42 min', '2 h', '3 días']);
  });
  test('week days', () => {
    expect([[1, 2, 3, 4, 5], [1, 3, 5], [6, 7], [1, 2, 3, 4, 5, 6, 7], [2]].map(showWeekdays)).toEqual(['Lun a vie', 'Lun, mié y vie', 'Sáb y dom', 'Todos los días', 'Mar']);
    expect(firstOf([1], '2026-12-29')).toBe('2027-01-04');
    expect(firstOf([2], '2026-12-29')).toBe('2026-12-29');
  });
  test('the next day that rings does not mind whether it is skipped', () => {
    const r = { date: '2026-12-28', local_time: '07:00', weekdays: [2, 4] };
    expect(nextDay(r, NOW - 1, LIMA)).toBe('2026-12-29');
    expect(nextDay(r, NOW, LIMA)).toBe('2026-12-31');
    expect(nextDay({ ...r, date: '2027-01-01' }, NOW, LIMA)).toBe('2027-01-05');
  });
  test('until the morning is 05:00, at least 4 hours away (D53)', () => {
    const at = (now: string, zone = LIMA) => new Date(untilMorning(Date.parse(now), zone)).toISOString();
    expect(at('2026-12-29T12:00:00Z')).toBe('2026-12-30T10:00:00.000Z');
    expect(at('2026-12-30T05:30:00Z')).toBe('2026-12-30T10:00:00.000Z'); // 00:30
    expect(at('2026-12-30T06:00:00Z')).toBe('2026-12-30T10:00:00.000Z'); // 01:00
    expect(at('2026-12-30T06:01:00Z')).toBe('2026-12-31T10:00:00.000Z');
    // The night of a change of hour.
    expect(at('2026-03-28T12:00:00Z', 'Europe/Madrid')).toBe('2026-03-29T03:00:00.000Z');
  });
  test('when it can be tried again', () => {
    expect([30, 3600, 18 * 3600].map((s) => showWhen(s, NOW, LIMA, 24))).toEqual(['en 30 segundos', 'hoy a las 08:00', 'mañana a las 01:00']);
  });
  test('the schedule can cross midnight, and its end is out', () => {
    expect([300, 1319, 1320, 0].map((m) => inSchedule(m, 300, 1320))).toEqual([true, true, false, false]);
    expect([1380, 0, 359, 360].map((m) => inSchedule(m, 1320, 360))).toEqual([true, true, true, false]);
  });
});

describe('alarms', () => {
  test('no step is shown as reached without the state that proves it', () => {
    const reached = (state: AlarmState) => stepsOf(state)?.filter((s) => s.status !== 'pending').map((s) => s.name).at(-1) ?? null;
    expect(Object.fromEntries(STATE_NAMES.map((s) => [s, reached(s)]))).toEqual({
      sent: 'sent', awaiting_approval: null, stored: 'stored', ringing: 'ringing', paused_between_rounds: 'ringing', stopped: 'stopped', awake: 'awake', no_answer: 'ringing', late: 'sent',
      not_delivered: null, unconfirmed: null, not_rung: null, cancel_pending: null, cancelled: null, unavailable: null,
    });
  });
  test('after "La apagó" it can be cancelled while it can ring again (D46)', () => {
    const stopped = alarm({ kind: 'now', state: 'stopped', at: NOW });
    expect(canCancel(stopped, NOW + 69 * MINUTE)).toBe(true);
    expect(canCancel(stopped, NOW + 70 * MINUTE)).toBe(false);
    for (const state of ['awake', 'cancelled', 'cancel_pending', 'not_rung', 'unavailable'] as const) expect(canCancel(alarm({ state }), NOW)).toBe(false);
  });
  test('one that repeats and is not available is not over (D50)', () => {
    const repeat = { weekdays: [1], until: NOW + 1000 };
    expect(isOver(alarm({ repeat, state: 'unavailable' }), NOW)).toBe(false);
    expect(isOver(alarm({ repeat, state: 'unavailable' }), NOW + 1000)).toBe(true);
    expect(canCancel(alarm({ repeat, state: 'unavailable' }), NOW)).toBe(true);
    expect([canEdit(alarm({ repeat, state: 'stored' }), NOW), canEdit(alarm({ repeat, state: 'awaiting_approval' }), NOW)]).toEqual([false, true]);
  });
  test('what already started is not edited', () => {
    expect(canEdit(alarm({ at: NOW + 1 }), NOW)).toBe(true);
    expect(canEdit(alarm({ at: NOW }), NOW)).toBe(false);
    expect(canEdit(alarm({ kind: 'now', state: 'sent' }), NOW)).toBe(false);
  });
  test('several people are one row, which shows what needs attention', () => {
    const group = 'f'.repeat(32);
    const [row, ...others] = rowsOf([alarm({ group, state: 'awake' }), alarm({ group, state: 'no_answer' }), alarm({ group, state: 'awake' })]);
    expect(others).toHaveLength(0);
    expect([row!.state, row!.same, row!.alarms.length]).toEqual(['no_answer', 1, 3]);
    // One of them was moved to another hour.
    expect(rowsOf([alarm({ group }), alarm({ group, local_time: '07:00' })])).toHaveLength(2);
  });
  test('sections', () => {
    const { now, next, done } = sectionsOf([alarm({ at: NOW + 2 }), alarm({ at: NOW + 1 }), alarm({ at: NOW - 1, state: 'late' }), alarm({ kind: 'now', at: NOW, state: 'ringing' }), alarm({ state: 'awake' })], NOW);
    expect([now.map((r) => r.state), next.map((r) => r.first.at - NOW), done.length]).toEqual([['ringing', 'late'], [1, 2], 1]);
  });
  test('whom I can wake up', () => {
    expect([canWake(null), canWake(TERMS), canWake({ ...TERMS, wake_now: false }), canWake({ ...TERMS, mode: 'ask' })]).toEqual(['none', 'now', 'ask', 'ask']);
  });
});

describe('before sending', () => {
  const draft = { date: '2026-12-30', time: '06:30', weekdays: [], hasText: false };
  const kinds = (terms: Terms | null, o: { time?: string; weekdays?: number[]; hasText?: boolean } = {}, mine: Outgoing[] = []) => expectFor(terms, { ...draft, ...o }, mine).map((e) => e.kind);
  test('schedule, approval and repetition', () => {
    expect(kinds(TERMS)).toEqual(['rings']);
    expect(kinds(TERMS, { time: '22:00' })).toEqual(['outside']);
    expect(kinds({ ...TERMS, mode: 'ask' })).toEqual(['asks']);
    expect(kinds(TERMS, { weekdays: [1] })).toEqual(['repeats']);
    expect(kinds(null)).toEqual(['no_permission']);
  });
  test('limits', () => {
    const at = (local_time: string, date = '2026-12-30') => alarm({ local_time, date });
    expect(kinds(TERMS, {}, [at('06:21')])).toEqual(['rings', 'too_close']);
    expect(kinds(TERMS, {}, [at('06:20')])).toEqual(['rings']);
    expect(kinds(TERMS, {}, [at('08:00'), at('09:00'), at('10:00')])).toEqual(['rings', 'day_full']);
    expect(kinds(TERMS, {}, [1, 2, 3, 4, 5].map((d) => at('08:00', `2027-01-0${d}`)))).toEqual(['rings', 'too_many']);
    expect(kinds({ ...TERMS, allow_text: false }, { hasText: true })).toEqual(['rings', 'no_text']);
  });
});

describe('one that repeats', () => {
  const repeat = { weekdays: [3, 5], until: NOW + 30 * 86_400_000 };
  const kinds = (weekdays: number[], date: string, mine: Outgoing[], perDay = 3) => expectFor({ ...TERMS, alarms_per_day: perDay }, { date, time: '06:35', weekdays, hasText: false }, mine).map((e) => e.kind);
  test('counts on each of its days', () => {
    const mine = [alarm({ repeat, state: 'unavailable' })];
    expect(kinds([], '2027-01-01', mine)).toEqual(['rings', 'too_close']);
    expect(kinds([], '2027-01-02', mine)).toEqual(['rings']);
    expect(kinds([5, 6], '2026-12-29', mine, 1)).toEqual(['repeats', 'day_full', 'too_close']);
    expect(kinds([6, 7], '2026-12-29', mine, 1)).toEqual(['repeats']);
    // A single one that falls on a day of the new one.
    expect(kinds([6], '2026-12-29', [alarm({ date: '2027-01-09' })])).toEqual(['repeats', 'too_close']);
  });
});

describe('codes', () => {
  const secret = 'f_AbCdEfGhIjKlMnOpQrSt-_';
  test('the code, the secret and the whole link', () => {
    expect(readSecret(inviteUrl('https://example.org', secret))).toEqual({ kind: 'friend', text: secret });
    expect(readSecret(` ${secret} `)).toEqual({ kind: 'friend', text: secret });
    expect(readSecret(secret.replace('f_', 'd_'))?.kind).toBe('login');
    expect(readSecret('abcd efgh')).toEqual({ kind: 'friend', text: 'ABCD-EFGH' });
    expect(readSecret('o1il-0000')?.text).toBe('0111-0000');
    for (const bad of ['', 'ABCD', 'ABCD-EFGHJ', 'UUUU-UUUU', 'https://example.org/i#x']) expect(readSecret(bad)).toBeNull();
  });
  test.each((JSON.parse(readFileSync(new URL('../../contract/vectors/links.json', import.meta.url), 'utf8')) as { cases: { name: string; text: string; kind: string | null; secret: string | null }[] }).cases)('contract: $name', ({ text, kind, secret }) => {
    expect(readSecret(text)).toEqual(kind === null ? null : { kind, text: secret });
  });
  test('the limit counts characters as the contract does', () => {
    expect(lengthOf('año 😀')).toBe(5);
    expect(cut('😀😀😀', 2)).toBe('😀😀');
  });
});

describe('groups and own names', () => {
  test('whoever leaves goes out of both', () => {
    let book = rename(EMPTY, 'a', ' Ani ');
    book = saveGroup(saveGroup(book, { id: '1', name: 'Uni', people: ['a', 'b'] }), { id: '2', name: 'Casa', people: ['a'] });
    expect(book.names).toEqual({ a: 'Ani' });
    expect(forget(book, 'a')).toEqual({ names: {}, groups: [{ id: '1', name: 'Uni', people: ['b'] }] });
    expect(readBook(JSON.stringify(book))).toEqual(book);
  });
  test('what is damaged is ignored', () => {
    for (const text of [null, '', '{', 'null', '[]', '{"names":{"a":1},"groups":[{"id":1}]}']) expect(readBook(text)).toEqual(EMPTY);
  });
});

describe('colors of people', () => {
  const people = Array.from({ length: 12 }, (_, i) => `person-${i * 7}`);
  test('nobody repeats while there is one free, whoever they are', () => {
    for (let from = 0; from < people.length; from++) {
      const list = [...people.slice(from), ...people.slice(0, from)];
      const colors = [...share(list).values()];
      expect(new Set(colors.slice(0, PALETTE)).size).toBe(PALETTE);
      expect(new Set(colors.slice(PALETTE, 2 * PALETTE)).size).toBe(PALETTE);
    }
  });
  test('whoever comes later does not change the others', () => {
    const before = share(people.slice(0, 4));
    const after = share(people);
    for (const [id, color] of before) expect(after.get(id)).toBe(color);
    expect(colorOf(before, 'somebody else')).toBeLessThan(PALETTE);
  });
});
