/** D50: an alarm that repeats, set by a friend. */
import { REPEAT_TRANSITIONS } from '@wake/contract';
import type { AlarmState, Outgoing } from '@wake/contract';
import { afterEach, describe, expect, test } from 'vitest';
import type { Client } from '../../tools/src/client.ts';
import type { Phone } from '../../tools/src/phone.ts';
import { DAY, HOUR, MINUTE, SECOND, World } from './support.ts';

const worlds: World[] = [];
const start = (o?: ConstructorParameters<typeof World>[0]): World => {
  const world = new World(o);
  worlds.push(world);
  return world;
};
afterEach(async () => {
  for (const world of worlds.splice(0)) await world.close();
});

const lima = (text: string): number => Date.parse(`${text}-05:00`);
/** Wednesday 30 December, 06:40. Thursday 31 is the first time. */
const DAILY = { kind: 'at', date: '2026-12-31', local_time: '07:00', repeat: { weekdays: [1, 2, 3, 4, 5, 6, 7] } } as const;
const daily = (o: Partial<{ date: string; local_time: string; weekdays: number[] }> = {}) =>
  ({ kind: 'at' as const, date: o.date ?? DAILY.date, local_time: o.local_time ?? DAILY.local_time, repeat: { weekdays: o.weekdays ?? [1, 2, 3, 4, 5, 6, 7] } });
async function couple(w: World, grant = {}): Promise<[Phone, Phone]> {
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto, grant);
  await w.advance(0);
  return [ana, beto];
}
const one = async (w: World, from: Client, to: Client, when: Parameters<World['create']>[2] = daily(), more = {}): Promise<Outgoing> => (await w.create(from, to, when, more)).results[0]!.alarm!;
async function accepted(w: World, ana: Client, beto: Phone, when = daily(), more = {}): Promise<string> {
  const { alarm } = await one(w, ana, beto, when, more);
  await w.advance(MINUTE);
  await beto.call('acceptAlarm', { params: { alarm }, approve: true });
  await w.advance(SECOND);
  return alarm;
}
const ringsAt = (phone: Phone, zone = 'America/Lima'): string[] =>
  phone.truth.filter((f, i, all) => f.type === 'ringing' && !all.slice(0, i).some((g) => g.type === 'ringing' && f.time - g.time < HOUR))
    .map((f) => new Date(f.time).toLocaleString('sv-SE', { timeZone: zone }).slice(0, 16));
const until = (w: World, text: string) => w.advance(lima(text) - w.time);
const bare = (value: unknown): string => JSON.stringify(value).replace(/[0-9a-f]{32}|[0-9a-f]{16}/g, 'id');

describe('S6: accepted one by one', () => {
  test('inside the schedule too: without accepting it, it never rings, and it can still be accepted days later', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const created = await one(w, ana, beto);
    expect(created).toMatchObject({ state: 'awaiting_approval', repeat: { weekdays: [1, 2, 3, 4, 5, 6, 7], until: w.time + 30 * DAY } });
    await until(w, '2027-01-02T12:00:00');
    expect([ringsAt(beto), await w.state(ana, created.alarm)]).toEqual([[], 'awaiting_approval']);
    const params = { alarm: created.alarm };
    await expect(beto.call('acceptAlarm', { params })).rejects.toThrow('approval_required');
    await beto.call('acceptAlarm', { params, approve: true });
    await w.advance(SECOND);
    expect(await w.state(ana, created.alarm)).toBe('stored');
    await until(w, '2027-01-03T07:00:01');
    expect(beto.sounding).toEqual([created.alarm]);
  });

  test('for oneself from the web, it also has to be accepted on the phone', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const web = await w.browserOf(beto);
    const { alarm, state } = await one(w, web, beto);
    expect(state).toBe('awaiting_approval');
    await expect(web.call('acceptAlarm', { params: { alarm } })).rejects.toThrow('phone_only');
    await until(w, '2026-12-31T08:00:00');
    expect(ringsAt(beto)).toEqual([]);
  });

  test('declined: it does not ring', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    await w.advance(MINUTE);
    await beto.call('declineAlarm', { params: { alarm } });
    await w.advance(SECOND);
    expect(await w.state(ana, alarm)).toBe('unavailable');
    await expect(beto.call('acceptAlarm', { params: { alarm }, approve: true })).rejects.toThrow('finished');
    await until(w, '2027-01-02T08:00:00');
    expect(ringsAt(beto)).toEqual([]);
  });
});

test('it rings on its days, also without a network, and ends by itself after 30 days, with a warning 3 days before', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const alarm = await accepted(w, ana, beto, daily({ weekdays: [1, 3, 5] }), { text: 'gym' });
  const end = (await w.see(ana, alarm))!.repeat!.until;
  w.offline.add(beto);
  await until(w, '2027-01-08T12:00:00');
  expect(ringsAt(beto)).toEqual(['2027-01-01 07:00', '2027-01-04 07:00', '2027-01-06 07:00', '2027-01-08 07:00']);
  expect(beto.alarms.get(alarm)!.text).toBe('gym');
  w.offline.delete(beto);
  await w.advance(end - 3 * DAY - w.time - 1);
  expect((await ana.sync()).notices).toEqual([]);
  await w.advance(1);
  expect((await ana.sync()).notices.map((n) => [n.kind, n.alarm])).toEqual([['repeat_ending', alarm]]);
  await w.advance(end - w.time);
  expect(await w.state(ana, alarm)).toBe('unavailable');
  const count = ringsAt(beto).length;
  await w.advance(2 * DAY);
  expect(ringsAt(beto)).toHaveLength(count);
  for (const who of [ana, beto]) for (const table of ['alarms', 'outgoing']) expect([...w.server.inspect(who.person)!.db.query(`SELECT id FROM ${table}`)], table).toEqual([]);
});

test('a change of hour moves the instant and not the wall clock; after a trip, the clock of the new place rules', async () => {
  const w = start({ start: Date.parse('2027-03-25T12:00:00Z') });
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto', 'Europe/Madrid')];
  await w.link(ana, beto);
  await w.advance(0);
  await accepted(w, ana, beto, daily({ date: '2027-03-26' }));
  await w.advance(4 * DAY);
  expect(ringsAt(beto, 'Europe/Madrid')).toEqual(['2027-03-26 07:00', '2027-03-27 07:00', '2027-03-28 07:00', '2027-03-29 07:00']);
  expect(beto.truth.filter((f) => f.type === 'ringing').map((f) => new Date(f.time).toISOString().slice(11, 16))).toContain('05:00');
  beto.truth.length = 0;
  await beto.travel('America/Lima');
  await w.advance(2 * DAY);
  expect(ringsAt(beto)).toEqual(['2027-03-30 07:00', '2027-03-31 07:00']);
});

describe('only the next one is skipped', () => {
  test('on the phone, without a network: that day it does not ring, the following one it does', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    w.offline.add(beto);
    beto.skipHere(alarm);
    await until(w, '2026-12-31T12:00:00');
    expect(ringsAt(beto)).toEqual([]);
    w.offline.delete(beto);
    beto.needsSync = true;
    await until(w, '2027-01-01T12:00:00');
    expect(ringsAt(beto)).toEqual(['2027-01-01 07:00']);
  });

  test('from the web it reaches the phone; bringing it back is allowing more and needs the fingerprint', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(beto);
    const alarm = await accepted(w, ana, beto);
    const skip = (from: Client, date: string | null, approve = false) => from.call('skipAlarm', { params: { alarm }, body: { date }, approve });
    await expect(skip(web, '2027-01-01')).rejects.toThrow('conflict');
    await skip(web, '2026-12-31');
    await w.advance(SECOND);
    expect((await beto.sync()).incoming[0]!.repeat!.skip).toBe('2026-12-31');
    await expect(skip(web, null)).rejects.toThrow('phone_only');
    await expect(skip(beto, null)).rejects.toThrow('approval_required');
    await skip(beto, null, true);
    await w.advance(SECOND);
    await until(w, '2026-12-31T08:00:00');
    expect(ringsAt(beto)).toEqual(['2026-12-31 07:00']);
    // Whoever set it cannot, nor see it.
    await expect(skip(ana, '2027-01-01')).rejects.toThrow('not_found');
  });

  test('a new phone also knows which day was skipped', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    beto.skipHere(alarm);
    await beto.synchronize();
    const fresh = await w.changePhone(beto);
    await fresh.synchronize();
    await until(w, '2027-01-01T12:00:00');
    expect([ringsAt(beto), ringsAt(fresh), await w.state(ana, alarm)]).toEqual([[], ['2027-01-01 07:00'], 'stored']);
  });
});

describe('editing and cancelling', () => {
  test('while nobody has accepted it, everything can change except the end; afterwards it needs another one', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm, repeat } = await one(w, ana, beto);
    await w.advance(HOUR);
    const params = { alarm };
    const edit = (body: object) => ana.call<{ alarm: Outgoing }>('updateAlarm', { params, body: { base_rev: 1, date: '2027-01-01', local_time: '08:00', ...body } });
    await expect(edit({ repeat: null })).rejects.toThrow('bad_request');
    expect((await edit({ repeat: { weekdays: [6, 7] } })).alarm).toMatchObject({ rev: 2, state: 'awaiting_approval', local_time: '08:00', repeat: { weekdays: [6, 7], until: repeat!.until } });
    await w.advance(SECOND);
    await beto.call('acceptAlarm', { params, approve: true });
    await w.advance(SECOND);
    await expect(edit({ base_rev: 2 })).rejects.toThrow('needs_acceptance');
    await until(w, '2027-01-04T12:00:00');
    expect(ringsAt(beto)).toEqual(['2027-01-02 08:00', '2027-01-03 08:00']);
    const single = await one(w, ana, beto, { kind: 'at', date: '2027-01-05', local_time: '10:00' });
    await expect(ana.call('updateAlarm', { params: { alarm: single.alarm }, body: { base_rev: 1, date: '2027-01-05', local_time: '10:00', repeat: { weekdays: [1] } } })).rejects.toThrow('bad_request');
  });

  test('S39: cancelled only when the phone confirms it, also while it rings', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    w.offline.add(beto);
    await until(w, '2026-12-31T07:00:10');
    expect((await ana.call<{ alarm: Outgoing }>('cancelAlarm', { params: { alarm } })).alarm.state).toBe('cancel_pending');
    await w.advance(10 * SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[alarm], 'cancel_pending']);
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[], 'cancelled']);
    await until(w, '2027-01-02T12:00:00');
    expect(ringsAt(beto)).toEqual(['2026-12-31 07:00']);
  });

  test('S7: each day of a repetition counts for the limits, and two of the same person do not ring together', async () => {
    const w = start();
    const [ana, beto] = await couple(w, { alarms_per_day: 2 });
    await one(w, ana, beto, daily({ weekdays: [1, 2] }));
    const reasonOf = async (when: Parameters<World['create']>[2]) => (await w.create(ana, beto, when)).results[0]!.reason;
    expect(await reasonOf({ kind: 'at', date: '2027-01-05', local_time: '07:05' })).toBe('too_close');
    expect(await reasonOf({ kind: 'at', date: '2027-01-06', local_time: '07:05' })).toBeNull();
    expect(await reasonOf(daily({ weekdays: [2, 4], local_time: '09:00' }))).toBeNull();
    expect(await reasonOf({ kind: 'at', date: '2027-01-12', local_time: '12:00' })).toBe('limit_reached');
    expect(await reasonOf(daily({ date: '2027-02-10' }))).toBe('limit_reached');
  });
});

describe('revoking and pausing', () => {
  test('S4: revoked without a network, not even the next one rings', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    await accepted(w, ana, beto);
    w.offline.add(beto);
    beto.revokeHere(ana.person);
    await until(w, '2027-01-01T12:00:00');
    expect(ringsAt(beto)).toEqual([]);
  });

  test('a new permission does not bring back a revoked one', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    await beto.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(MINUTE);
    await beto.call('putGrant', { params: { person: ana.person }, body: {}, approve: true });
    await until(w, '2027-01-02T12:00:00');
    expect([ringsAt(beto), await w.state(ana, alarm)]).toEqual([[], 'unavailable']);
  });

  test('a pause with an end only takes the days inside, and it is told in time and never at the moment', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    const live = w.live(ana);
    await until(w, '2026-12-31T07:00:20');
    beto.silenceHere(ana.person, lima('2027-01-02T12:00:00'));
    beto.needsSync = true;
    await until(w, '2026-12-31T20:59:59');
    expect([live, await w.state(ana, alarm)]).toEqual([[], 'stored']);
    await w.advance(SECOND);
    expect(await w.state(ana, alarm)).toBe('unavailable');
    expect((await ana.sync()).notices.map((n) => n.kind)).toEqual(['will_not_ring']);
    await until(w, '2027-01-02T20:59:59');
    expect(await w.state(ana, alarm)).toBe('unavailable');
    await w.advance(SECOND);
    expect(await w.state(ana, alarm)).toBe('stored');
    await until(w, '2027-01-04T06:00:00');
    expect(ringsAt(beto)).toEqual(['2026-12-31 07:00', '2027-01-03 07:00']);
  });

  test('D44: revoking from the web silences the one of today', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(beto);
    await accepted(w, ana, beto);
    await until(w, '2026-12-30T18:00:00');
    await web.sync();
    await until(w, '2026-12-31T05:00:00');
    await web.sync();
    await until(w, '2026-12-31T07:00:10');
    await web.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(SECOND);
    expect(beto.sounding).toEqual([]);
    await until(w, '2027-01-02T12:00:00');
    expect(ringsAt(beto)).toEqual(['2026-12-31 07:00']);
  });

  test.each(['later', 'at_once'] as const)('S18, told %s: revoked, blocked, declined or paused, whoever set it sees the same at the same time, also when cancelling', async (told) => {
    const cases: Record<string, (beto: Phone, ana: Phone, alarm: string) => Promise<unknown>> = {
      revoked: (beto, ana) => beto.call('revokeGrant', { params: { person: ana.person } }),
      blocked: (beto, ana) => beto.call('blockPerson', { params: { person: ana.person } }),
      paused: (beto, ana) => beto.call('pausePerson', { params: { person: ana.person }, body: { until: null } }),
      declined: (beto, _ana, alarm) => beto.call('declineAlarm', { params: { alarm } }),
    };
    const seen = new Map<string, string>();
    for (const [name, act] of Object.entries(cases)) {
      const w = start();
      const [ana, beto] = await couple(w);
      const alarm = await accepted(w, ana, beto);
      await beto.tellRepeats(told);
      const live = w.live(ana);
      await until(w, '2026-12-31T07:30:00');
      await act(beto, ana, alarm);
      await w.advance(SECOND);
      expect(await w.state(ana, alarm), name).toBe(told === 'at_once' ? 'unavailable' : 'stored');
      const looks: unknown[] = [await ana.sync()];
      for (let hours = 0; hours < 60; hours += 6) {
        await w.advance(6 * HOUR);
        looks.push(await ana.sync());
      }
      const edit = await ana.raw('updateAlarm', { params: { alarm }, body: { base_rev: 1, date: '2027-01-05', local_time: '08:00' } });
      looks.push([edit.status, await edit.json()]);
      for (let n = 0; n < 2; n++) {
        looks.push((await ana.call<object>('cancelAlarm', { params: { alarm } })));
        await w.advance(SECOND);
      }
      seen.set(name, bare([looks, await ana.sync(), live, w.pushesTo(ana)]));
    }
    const [first] = seen.values();
    for (const [name, text] of seen) expect(text, name).toBe(first);
    expect(first).toContain('"state":"cancelled"');
  });
});

test.each(['later', 'at_once'] as const)('D50, told %s: nothing that whoever set it can see tells what happened on a day', async (told) => {
  const days: Record<string, (w: World, beto: Phone, alarm: string, ana: Phone) => Promise<void> | void> = {
    'nobody stopped it': () => {},
    'stopped and awake': async (w, beto, alarm) => { beto.stop(); await w.advance(3 * SECOND); beto.awake(alarm); },
    'stopped, and it rang again': async (w, beto) => { beto.stop(); await w.advance(6 * MINUTE + SECOND); beto.stop(); },
    'silenced until the afternoon': (w, beto, _alarm, ana) => { beto.silenceHere(ana.person, w.time + 8 * HOUR); beto.needsSync = true; },
    'silenced from the web': async (w, beto, _alarm, ana) => { await beto.call('pausePerson', { params: { person: ana.person }, body: { until: w.time + 8 * HOUR } }); },
    'skipped the day before': () => {},
    'turned off at that time': () => {},
    'a phone that tells too much': async (w, beto, alarm) => {
      const event = { alarm, rev: 2, at: w.time };
      await beto.call('pushEvents', { body: { events: [{ ...event, event_id: 'too-much-too-much-1', n: 50, type: 'ringing', until: w.time + MINUTE }, { ...event, event_id: 'too-much-too-much-2', n: 51, type: 'awake' }] } });
    },
  };
  const seen = new Map<string, string>();
  for (const [name, act] of Object.entries(days)) {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    await beto.tellRepeats(told);
    const live = w.live(ana);
    const looks: unknown[] = [];
    const look = async () => {
      looks.push(await ana.sync(), await ana.call('seeCard', { params: { person: beto.person } }));
      const edit = await ana.raw('updateAlarm', { params: { alarm }, body: { base_rev: 2, date: '2027-01-05', local_time: '08:00' } });
      looks.push([edit.status, await edit.json()]);
    };
    if (name.startsWith('skipped')) beto.skipHere(alarm);
    await until(w, '2026-12-31T06:59:00');
    if (name.startsWith('turned off')) w.off.add(beto);
    await until(w, '2026-12-31T07:00:20');
    expect(beto.sounding.length, name).toBe(/^(skipped|turned)/.test(name) ? 0 : 1);
    await act(w, beto, alarm, ana);
    for (const minute of ['07:07', '07:12', '07:20', '08:00']) {
      await until(w, `2026-12-31T${minute}:00`);
      await look();
    }
    w.off.delete(beto);
    beto.restart();
    for (let n = 0; n < 6; n++) {
      await w.advance(3 * HOUR);
      await look();
    }
    // Neither does the server know: what it does not have cannot leak.
    expect(JSON.stringify([...w.server.inspect(beto.person)!.db.query('SELECT events FROM alarms')])).not.toMatch(/ringing|round_ended|stopped|awake|no_answer|not_rung/);
    // The history of the phone does have it.
    expect(beto.truth.some((f) => f.private), name).toBe(!name.startsWith('skipped'));
    seen.set(name, bare([looks, live, w.pushesTo(ana)]));
  }
  const [first] = seen.values();
  for (const [name, text] of seen) expect(text, name).toBe(first);
  expect(first).toContain('"state":"stored"');
});

describe('D57: whoever receives chooses when it is told', () => {
  const setting = async (from: Client) => (await from.sync()).me.repeat_changes;

  test('"later" from the beginning; "at once" shares more, so it takes the fingerprint on the phone, and going back does not', async () => {
    const w = start();
    const [, beto] = await couple(w);
    const web = await w.browserOf(beto);
    const choose = (from: Client, repeat_changes: string, approve = false) => from.call('updateMe', { body: { repeat_changes }, approve });
    expect([await setting(beto), await setting(web)]).toEqual(['later', 'later']);
    await expect(choose(web, 'at_once')).rejects.toThrow('phone_only');
    await expect(choose(beto, 'at_once')).rejects.toThrow('approval_required');
    await choose(beto, 'at_once', true);
    await beto.synchronize();
    expect([await setting(web), beto.repeatChanges]).toEqual(['at_once', 'at_once']);
    // Asking again for what is already chosen, or changing something else, is not sharing more.
    await choose(web, 'at_once');
    await web.call('updateMe', { body: { name: 'Beto 2' } });
    expect(await setting(web)).toBe('at_once');
    await choose(web, 'later');
    // As with the name: the phone sees it when it asks, for example when the app is opened. It rings the same.
    await beto.synchronize();
    expect([await setting(web), beto.repeatChanges]).toEqual(['later', 'later']);
    await expect(choose(web, 'never')).rejects.toThrow('bad_request');
  });

  test('at once: the state, the notice and the live channel, when it stops being available and when it is again', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    await beto.tellRepeats('at_once');
    const live = w.live(ana);
    const told = () => live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []));
    await until(w, '2026-12-31T15:12:00');
    await beto.call('pausePerson', { params: { person: ana.person }, body: { until: null } });
    await w.advance(SECOND);
    expect([told(), (await ana.sync()).notices.map((n) => n.kind), w.pushesTo(ana, 'notice').length]).toEqual([['unavailable'], ['will_not_ring'], 1]);
    await beto.call('resumePerson', { params: { person: ana.person }, approve: true });
    await w.advance(SECOND);
    expect([told(), await w.state(ana, alarm)]).toEqual([['unavailable', 'stored'], 'stored']);
    await until(w, '2027-01-01T07:00:01');
    expect(beto.sounding).toEqual([alarm]);
  });

  test('what was already waiting keeps its hour, and what is decided next is told at once', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const carla = await w.person('Carla');
    await w.link(carla, beto);
    const alarm = await accepted(w, ana, beto);
    const hers = await accepted(w, carla, beto, daily({ local_time: '09:00' }));
    await until(w, '2026-12-31T07:00:20');
    await beto.call('pausePerson', { params: { person: ana.person }, body: { until: null } });
    await w.advance(MINUTE);
    const live = w.live(ana);
    await beto.tellRepeats('at_once');
    await w.advance(MINUTE);
    // Not even if the pause becomes a revocation in the meantime: it would tell that something was waiting.
    await beto.call('revokeGrant', { params: { person: ana.person } });
    await beto.call('revokeGrant', { params: { person: carla.person } });
    await w.advance(SECOND);
    expect([await w.state(ana, alarm), await w.state(carla, hers)]).toEqual(['stored', 'unavailable']);
    await until(w, '2026-12-31T20:59:59');
    expect([live, await w.state(ana, alarm)]).toEqual([[], 'stored']);
    await w.advance(SECOND);
    expect(await w.state(ana, alarm)).toBe('unavailable');
  });

  test('back to "later", the next one waits again', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const alarm = await accepted(w, ana, beto);
    await beto.tellRepeats('at_once');
    await beto.tellRepeats('later');
    await until(w, '2026-12-31T07:00:20');
    await beto.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(HOUR);
    expect(await w.state(ana, alarm)).toBe('stored');
  });

  test('neither the choice nor a change of it reaches whoever set the alarm', async () => {
    const seen: string[] = [];
    for (const told of ['later', 'at_once'] as const) {
      const w = start();
      const [ana, beto] = await couple(w);
      const alarm = await accepted(w, ana, beto);
      const [live, pushes, seq] = [w.live(ana), w.pushesTo(ana).length, (await ana.sync()).seq];
      await beto.tellRepeats(told);
      await w.advance(HOUR);
      expect([live, w.pushesTo(ana).length, (await ana.sync()).seq]).toEqual([[], pushes, seq]);
      const { me: _me, ...rest } = await ana.sync();
      const edit = await ana.raw('updateAlarm', { params: { alarm }, body: { base_rev: 2, date: '2027-01-05', local_time: '08:00' } });
      seen.push(bare([rest, await ana.call('seeCard', { params: { person: beto.person } }), edit.status, await edit.json()]));
    }
    expect(seen[1]).toBe(seen[0]);
  });
});

test('the message of FCM carries the days, and the states follow the table', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const live = w.live(ana);
  const alarm = await accepted(w, ana, beto);
  const states: AlarmState[] = live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []));
  expect(states).toEqual(['sent', 'stored']);
  expect(REPEAT_TRANSITIONS.awaiting_approval).toContain('sent');
  expect(REPEAT_TRANSITIONS.sent).toContain('stored');
  expect(w.pushes.filter((p) => p.data.type === 'alarm').map((p) => p.data)).toEqual([expect.objectContaining({ alarm, weekdays: '1,2,3,4,5,6,7', local_time: '07:00' })]);
});
