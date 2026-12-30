import { readFileSync } from 'node:fs';
import { AcceptInvite, CreateAlarm, DEFAULT_GRANT, GrantSettings, ROUTES, UpdateAlarm, matchRoute } from '@wake/contract';
import { expect, test } from 'vitest';
import { generated } from '../scripts/generate.ts';

test('the generated files are up to date (npm run generate)', () => {
  for (const [name, content] of Object.entries(generated())) {
    expect(readFileSync(new URL(`../generated/${name}`, import.meta.url), 'utf8').replaceAll('\r\n', '\n'), name).toBe(content);
  }
});

test('repetition: days in order, without repeats; and voice has its place, but nobody can use it yet', () => {
  const at = { kind: 'at', request_id: 'x'.repeat(16), to: ['a'.repeat(32)], date: '2027-01-01', local_time: '07:00' };
  expect(CreateAlarm.safeParse({ ...at, repeat: null, voice: null }).success).toBe(true);
  expect(CreateAlarm.safeParse({ ...at, repeat: { weekdays: [1, 5, 7] } }).success).toBe(true);
  for (const weekdays of [[], [0], [8], [5, 1], [1, 1], [1.5]]) expect(CreateAlarm.safeParse({ ...at, repeat: { weekdays } }).success).toBe(false);
  expect(CreateAlarm.safeParse({ ...at, kind: 'now', date: undefined, local_time: undefined, repeat: { weekdays: [1] } }).success).toBe(false);
  expect(CreateAlarm.safeParse({ ...at, voice: 'x' }).success).toBe(false);
  expect(UpdateAlarm.safeParse({ base_rev: 1, date: '2027-01-01', local_time: '07:00', repeat: null }).success).toBe(true);
});

test('a permission without details takes the initial values of the decisions', () => {
  expect(GrantSettings.parse({})).toEqual(DEFAULT_GRANT);
  expect(AcceptInvite.safeParse({ secret: 'ABCD-1234', grant: { extra: 1 } }).success).toBe(false);
});

test('no two routes answer the same path', () => {
  const ids = { person: 'a'.repeat(32), alarm: 'b'.repeat(32), device: 'c'.repeat(16), invite: 'd'.repeat(16), notice: 'e'.repeat(16) };
  for (const [name, route] of Object.entries(ROUTES)) {
    const path = route.path.replace(/:(\w+)/g, (_, k: keyof typeof ids) => ids[k]);
    expect(matchRoute(route.method, path)?.name).toBe(name);
  }
});
