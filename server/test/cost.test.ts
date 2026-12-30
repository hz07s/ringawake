/**
 * Rows written, which is what runs out first in the free plan: 100,000 a day.
 * Counted on node:sqlite: each changed row, plus one for each `setAlarm`. No table here has a second index, so it is the
 * same count as in Cloudflare; docs/servidor.md tells how to compare it with `rowsWritten`.
 */
import { LIMITS } from '@wake/contract';
import { expect, test } from 'vitest';
import type { Phone } from '../../tools/src/phone.ts';
import { ROWS_PER_DAY } from '../src/core.ts';
import { DAY, HOUR, MINUTE, SECOND, World } from './support.ts';

test('rows written by each alarm and by a normal day', async () => {
  const w = new World();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto, {}, {});
  await w.advance(MINUTE);
  const rows = () => [ana, beto].map((p) => w.server.inspect(p.person)!.rowsWritten).reduce((a, b) => a + b);
  const measure = async (work: () => Promise<unknown>): Promise<number> => {
    const before = rows();
    await work();
    return rows() - before;
  };
  const wake = async (o: Parameters<World['create']>[2], from: Phone, to: Phone, until: number) => {
    const { alarm } = (await w.create(from, to, o, { text: 'your exam' })).results[0]!;
    await w.advance(until);
    to.stop();
    await w.advance(20 * SECOND);
    to.awake(alarm!.alarm);
    await w.advance(MINUTE);
  };
  const quiet = await measure(() => w.advance(DAY));
  const now = await measure(async () => { await wake({}, ana, beto, 10 * SECOND); await w.advance(26 * HOUR); });
  const at = await measure(async () => { await wake({ kind: 'at', date: '2027-01-02', local_time: '07:00' }, ana, beto, Date.parse('2027-01-02T12:00:05Z') - w.time); await w.advance(26 * HOUR); });
  w.offline.add(beto);
  const lost = await measure(async () => { await w.create(ana, beto); await w.advance(26 * HOUR); });
  w.offline.delete(beto);
  console.log(`Rows, both people together: a day without alarms ${quiet}, "wake now" ${now}, "at a time" ${at}, phone turned off ${lost}`);
  // The estimate of the report: 65 per person and day with 2 alarms.
  expect((2 * Math.max(now, at) + quiet) / 2).toBeLessThanOrEqual(65);
  expect(lost).toBeLessThanOrEqual(80);
  await w.close();
});

test('D50: one that repeats costs less than one alarm a day', async () => {
  const w = new World();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  await w.advance(MINUTE);
  const rows = () => [ana, beto].map((p) => w.server.inspect(p.person)!.rowsWritten).reduce((a, b) => a + b);
  const before = rows();
  const { alarm } = (await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '07:00', repeat: { weekdays: [1, 2, 3, 4, 5, 6, 7] } })).results[0]!;
  await w.advance(MINUTE);
  await beto.call('acceptAlarm', { params: { alarm: alarm!.alarm }, approve: true });
  await w.advance(MINUTE);
  const setting = rows() - before;
  await w.advance(10 * DAY);
  const daily = (rows() - before - setting) / 10;
  console.log(`Rows of one that repeats, both people together: ${setting} to set it and accept it, and ${daily} each day, with the day itself`);
  expect(setting).toBeLessThanOrEqual(50);
  expect(daily).toBeLessThanOrEqual(8);
  await w.close();
});

test('D48: the limit is far above the heaviest day that somebody can have', async () => {
  const w = new World();
  const ana = await w.person('Ana');
  const friends: Phone[] = [];
  const all = { start_min: 0, end_min: 1440, now_per_day: 3, alarms_per_day: 3 };
  for (let n = 0; n < LIMITS.recipients; n++) {
    if (n % LIMITS.invitesPerHour === 0) await w.advance(HOUR);
    const friend = await w.person(`Friend ${n}`);
    await w.link(ana, friend, all, all);
    friends.push(friend);
  }
  // It starts with the UTC day, which is when the count does.
  await w.advance(DAY - (w.time % DAY) + MINUTE);
  const rowsOf = (p: Phone) => w.server.inspect(p.person)!.rowsWritten;
  const before = rowsOf(ana);
  // She wakes all her friends together 3 times and leaves them 2 alarms, and each one is stopped, rings again and is confirmed.
  for (let round = 0; round < 3; round++) {
    const { results } = await w.create(ana, friends, {}, { text: 'your exam' });
    expect(results.filter((r) => r.state === 'sent').length).toBe(friends.length);
    if (round < 2) await w.create(ana, friends, { kind: 'at', date: new Date(w.time - 5 * HOUR).toISOString().slice(0, 10), local_time: round === 0 ? '20:30' : '21:30' }, { text: 'your exam' });
    await w.advance(3 * MINUTE + 10 * SECOND);
    for (const f of friends) f.stop();
    await w.advance(5 * MINUTE + 5 * SECOND);
    for (const f of friends) f.stop();
    await w.advance(5 * MINUTE + 5 * SECOND);
    results.forEach(({ alarm }, i) => friends[i]!.awake(alarm!.alarm));
    await w.advance(35 * MINUTE);
  }
  // And they wake her.
  for (const f of friends) await w.create(f, ana);
  await w.advance(20 * MINUTE);
  const heavy = rowsOf(ana) - before;
  console.log(`Rows of one person in a very heavy day, with ${friends.length} friends: ${heavy}; the limit is ${ROWS_PER_DAY}`);
  expect(w.time % DAY).toBeGreaterThan(HOUR);
  expect(heavy * 2).toBeLessThan(ROWS_PER_DAY);
  await w.close();
});
