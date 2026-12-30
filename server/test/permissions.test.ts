import type { CreatedAlarms, Link } from '@wake/contract';
import { afterEach, describe, expect, test } from 'vitest';
import type { Client } from '../../tools/src/client.ts';
import type { Phone } from '../../tools/src/phone.ts';
import { DAY, HOUR, MINUTE, SECOND, T0, World } from './support.ts';

let world: World;
const start = (o?: ConstructorParameters<typeof World>[0]): World => (world = new World(o));
afterEach(() => world.close());

const only = (created: CreatedAlarms) => created.results[0]!;
const linkOf = async (phone: { sync(): Promise<{ links: Link[] }> }, person: string): Promise<Link> => (await phone.sync()).links.find((l) => l.person === person)!;
const lima = (text: string): number => Date.parse(`${text}-05:00`);
const UNAVAILABLE = { alarm: null, state: 'unavailable', reason: null };

test('S1: without a permission in force, for that person and in that direction, nothing rings', async () => {
  const w = start();
  const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
  await w.link(ana, beto);
  // Carla has no link. Beto has one, but only in the other direction.
  expect(only(await w.create(carla, beto))).toEqual({ to: beto.person, ...UNAVAILABLE });
  expect(only(await w.create(beto, ana))).toEqual({ to: ana.person, ...UNAVAILABLE });
  await w.advance(MINUTE);
  expect([...ana.truth, ...beto.truth]).toEqual([]);
  expect(only(await w.create(ana, beto)).state).toBe('sent');
  await w.advance(SECOND);
  expect(beto.sounding).toHaveLength(1);
});

describe('S2: the server and the phone check on their own', () => {
  test('the server refuses even if the request does not come from the app', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    await beto.call('revokeGrant', { params: { person: ana.person } });
    expect(only(await w.create(ana, beto))).toEqual({ to: beto.person, ...UNAVAILABLE });
  });

  test('a valid message for a link deleted on the phone does not ring, and whoever set it sees "not available"', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const { alarm } = only(await w.create(ana, beto));
    await w.refuseAlone(beto);
    expect(beto.truth.map((f) => f.type)).toEqual(['refused']);
    await w.advance(5 * MINUTE);
    expect([beto.truth.length, await w.state(ana, alarm!.alarm)]).toEqual([1, 'unavailable']);
  });

  test('what the phone has just restricted, and the server does not know yet, also rules', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    beto.revokeHere(ana.person);
    const { alarm } = only(await w.create(ana, beto));
    await w.advance(5 * MINUTE);
    expect(beto.truth.map((f) => f.type)).not.toContain('ringing');
    expect(await w.state(ana, alarm!.alarm)).toBe('unavailable');
  });
});

describe('S3: allowing more needs the fingerprint or PIN on the phone that rings', () => {
  test('without approval, or from the web, nothing changes; with it, it does', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto, { now_per_day: 1 });
    const web = await w.browserOf(beto);
    const params = { person: ana.person };
    const wider = { ...(await linkOf(beto, ana.person)).i_allow!.settings, now_per_day: 2 };
    await expect(beto.call('putGrant', { params, body: wider })).rejects.toThrow('approval_required');
    await expect(web.call('putGrant', { params, body: wider })).rejects.toThrow('phone_only');
    expect((await linkOf(beto, ana.person)).i_allow!.settings.now_per_day).toBe(1);
    await beto.call('putGrant', { params, body: wider, approve: true });
    expect((await linkOf(beto, ana.person)).i_allow!.settings.now_per_day).toBe(2);
    // Allowing less, from anywhere and without a key.
    await web.call('putGrant', { params, body: { ...wider, now_per_day: 0 } });
    expect((await linkOf(beto, ana.person)).i_allow!.settings.now_per_day).toBe(0);
  });

  test('linking with a permission, resuming, unblocking, trusting and accepting: all of them need it', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
    await expect(beto.call('acceptInvite', { body: { secret: link.secret, grant: {} } })).rejects.toThrow('approval_required');
    await w.link(ana, beto);
    const web = await w.browserOf(beto);
    const params = { person: ana.person };
    for (const name of ['resumePerson', 'trustPerson'] as const) {
      await expect(beto.call(name, { params })).rejects.toThrow('approval_required');
      await expect(web.call(name, { params })).rejects.toThrow('phone_only');
    }
    await expect(beto.call('resumeAll')).rejects.toThrow('approval_required');
    await expect(beto.call('unblockPerson', { params })).rejects.toThrow('approval_required');
    await expect(beto.call('updateMe', { body: { now_total_per_day: 7 } })).rejects.toThrow('approval_required');
    await expect(web.call('updateMe', { body: { now_total_per_day: 7 } })).rejects.toThrow('phone_only');
    await web.call('updateMe', { body: { now_total_per_day: 5 } });
    const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '03:00' }));
    await expect(beto.call('acceptAlarm', { params: { alarm: alarm!.alarm } })).rejects.toThrow('approval_required');
    await expect(web.call('acceptAlarm', { params: { alarm: alarm!.alarm } })).rejects.toThrow('phone_only');
  });

  test('a signature does not serve twice, nor for something else, nor late, nor with another key', async () => {
    const w = start();
    const [ana, beto, eva] = [await w.person('Ana'), await w.person('Beto'), await w.person('Eva')];
    await w.link(ana, beto);
    const path = `/v1/links/${ana.person}/resume`;
    const signed = async (o: Partial<Parameters<typeof beto.key.sign>[0]> = {}, key = beto.key) => {
      const { nonce } = await beto.call<{ nonce: string }>('startApproval');
      return { 'x-approval': key.sign({ method: 'POST', path, person: beto.person, device: beto.device, nonce, body: '', ...o }) };
    };
    const params = { person: ana.person };
    const good = await signed();
    await beto.call('resumePerson', { params, headers: good });
    await expect(beto.call('resumePerson', { params, headers: good })).rejects.toThrow('approval_invalid');
    await expect(beto.call('resumeAll', { headers: await signed() })).rejects.toThrow('approval_invalid');
    await expect(beto.call('resumePerson', { params, headers: await signed({ body: '{}' }) })).rejects.toThrow('approval_invalid');
    await expect(beto.call('resumePerson', { params, headers: await signed({}, eva.key) })).rejects.toThrow('approval_invalid');
    const late = await signed();
    w.time += 2 * MINUTE;
    await expect(beto.call('resumePerson', { params, headers: late })).rejects.toThrow('approval_invalid');
    await expect(beto.call('resumePerson', { params, headers: { 'x-approval': 'nonsense' } })).rejects.toThrow('approval_invalid');
  });

  test('whoever steals the session cannot bring their own key: it waits a day', async () => {
    const w = start();
    const [ana, beto, thief] = [await w.person('Ana'), await w.person('Beto'), await w.person('Eva')];
    await w.link(ana, beto);
    const { works_from: from } = await beto.call<{ works_from: number }>('replaceKey', { body: { approval_key: thief.key.publicKey } });
    expect(from).toBe(w.time + DAY);
    (beto as { key: unknown }).key = thief.key;
    await expect(beto.call('resumeAll', { approve: true })).rejects.toThrow('approval_invalid');
    w.time = from;
    await beto.call('resumeAll', { approve: true });
  });
});

test('S4: cutting without a connection works at once on the phone, and the server is equal when the network returns', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '07:00' }));
  await w.advance(MINUTE);
  expect(await w.state(ana, alarm!.alarm)).toBe('stored');
  w.offline.add(beto);
  beto.revokeHere(ana.person);
  await w.advance(30 * MINUTE);
  expect(beto.truth.some((f) => f.type === 'ringing')).toBe(false);
  // Without news it could have rung: nothing is claimed.
  expect(await w.state(ana, alarm!.alarm)).toBe('unconfirmed');
  w.offline.delete(beto);
  beto.needsSync = true;
  await w.advance(SECOND);
  expect((await linkOf(beto, ana.person)).i_allow).toBeNull();
  expect(only(await w.create(ana, beto))).toEqual({ to: beto.person, ...UNAVAILABLE });
});

test.each([
  ['04:59', lima('2026-12-30T04:59:59'), undefined, 'outside_schedule'],
  ['05:00', lima('2026-12-30T05:00:00'), undefined, null],
  ['21:59', lima('2026-12-30T21:59:59'), undefined, null],
  ['22:00', lima('2026-12-30T22:00:00'), undefined, 'outside_schedule'],
  ['05:00 in Arequipa and 11:00 in Madrid', lima('2026-12-30T05:00:00'), 'Europe/Madrid', null],
  ['17:00 in Arequipa and 23:00 in Madrid', lima('2026-12-30T17:00:00'), 'Europe/Madrid', 'outside_schedule'],
])('S5: "wake now" only rings from 05:00 to 22:00 of whoever receives: %s', async (_name, time, zone, reason) => {
  const w = start({ start: time - HOUR });
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto', zone)];
  await w.link(ana, beto);
  w.time = time;
  const result = only(await w.create(ana, beto));
  expect([result.state, result.reason]).toEqual([reason ? 'unavailable' : 'sent', reason]);
  await w.advance(SECOND / 2);
  expect(beto.sounding).toHaveLength(reason ? 0 : 1);
});

describe('S6: outside the schedule it only rings if it is accepted', () => {
  test('without an answer it does not ring; accepted, it does', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const first = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '03:00' })).alarm!;
    const second = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '03:30' })).alarm!;
    expect(first.state).toBe('awaiting_approval');
    await w.advance(MINUTE);
    expect((await beto.sync()).incoming.map((i) => i.action)).toEqual(['ask', 'ask']);
    await beto.call('acceptAlarm', { params: { alarm: second.alarm }, approve: true });
    await w.advance(SECOND);
    expect(await w.state(ana, second.alarm)).toBe('stored');
    await w.advance(lima('2026-12-31T03:30:01') - w.time);
    expect(beto.sounding).toEqual([second.alarm]);
    expect(beto.truth.some((f) => f.alarm === first.alarm && f.type === 'ringing')).toBe(false);
    expect(await w.state(ana, first.alarm)).toBe('unavailable');
  });

  test('"only proposals": every alarm waits and there is no "wake now"', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto, { mode: 'ask' });
    expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
    const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '09:00' }));
    expect(alarm!.state).toBe('awaiting_approval');
    await beto.call('declineAlarm', { params: { alarm: alarm!.alarm } });
    await w.advance(SECOND);
    expect(await w.state(ana, alarm!.alarm)).toBe('unavailable');
  });
});

describe('S7: limits', () => {
  test('of 20 simultaneous requests only one passes', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const results = (await Promise.all(Array.from({ length: 20 }, () => w.create(ana, beto)))).map(only);
    expect(results.filter((r) => r.state === 'sent')).toHaveLength(1);
    expect(results.filter((r) => r.reason === 'too_soon')).toHaveLength(19);
  });

  test('a double tap with the same request is one alarm, and the same request cannot ask for something else', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const body = { kind: 'now', request_id: 'the-same-request-id', to: [beto.person] };
    const [a, b] = await Promise.all([ana.call<CreatedAlarms>('createAlarm', { body }), ana.call<CreatedAlarms>('createAlarm', { body })]);
    const c = await ana.call<CreatedAlarms>('createAlarm', { body });
    expect(new Set([a, b, c].map((r) => only(r).alarm!.alarm)).size).toBe(1);
    await expect(ana.call('createAlarm', { body: { ...body, text: 'x' } })).rejects.toThrow('conflict');
  });

  test('D62: repeating the request gives the state of now, for each person', async () => {
    const w = start();
    const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
    await w.link(ana, beto);
    await w.link(ana, carla);
    const dora = await w.person('Dora');
    const again = (to: Phone[]) => ana.call<CreatedAlarms>('createAlarm', { body: { kind: 'now', request_id: 'the-same-request-id', to: to.map((p) => p.person) } });
    const all = [beto, carla, dora];
    const first = await again(all);
    expect(first.results.map((r) => r.state)).toEqual(['sent', 'sent', 'unavailable']);
    await w.advance(10 * SECOND);
    beto.stop();
    await w.advance(SECOND);
    const second = await again(all);
    expect(second.results.map((r) => [r.state, r.alarm?.state])).toEqual([['stopped', 'stopped'], ['ringing', 'ringing'], ['unavailable', undefined]]);
    expect(second.results.map((r) => r.alarm?.alarm)).toEqual(first.results.map((r) => r.alarm?.alarm));
    expect(second.group).toBe(first.group);
    // As in the list: the result is hidden 2 hours later.
    await w.advance(4 * HOUR);
    expect((await again(all)).results.map((r) => r.alarm)).toEqual([null, null, null]);
    expect((await ana.sync()).outgoing).toEqual([]);
  });

  test('5 minutes since the previous one ended, and 3 a day', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    for (let time = 1; time <= 3; time++) {
      const { alarm } = only(await w.create(ana, beto));
      await w.advance(SECOND);
      // While it rings there cannot be another.
      expect(only(await w.create(ana, beto)).reason).toBe(time === 3 ? 'limit_reached' : 'too_soon');
      beto.stop();
      beto.alarms.get(alarm!.alarm)!.phase = 'over';
      await w.advance(0);
      await w.advance(5 * MINUTE - 1);
      expect(only(await w.create(ana, beto)).reason).toBe(time === 3 ? 'limit_reached' : 'too_soon');
      await w.advance(1);
    }
    expect(await ana.call('seeCard', { params: { person: beto.person } })).toEqual({ ready: true, now_left: 0 });
    expect(only(await w.create(ana, beto)).reason).toBe('limit_reached');
    // The next day, on the clock of whoever receives.
    await w.advance(lima('2026-12-31T05:00:00') - w.time);
    expect(only(await w.create(ana, beto)).state).toBe('sent');
  });

  test('30 minutes after "I am awake" without "wake now", for everybody and without saying why', async () => {
    const w = start();
    const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
    await w.link(ana, beto);
    await w.link(carla, beto);
    const { alarm } = only(await w.create(ana, beto));
    await w.advance(SECOND);
    beto.stop();
    beto.awake(alarm!.alarm);
    await w.advance(0);
    const awakeAt = w.time;
    expect(only(await w.create(carla, beto))).toMatchObject(UNAVAILABLE);
    w.time = awakeAt + 30 * MINUTE - 1;
    expect(only(await w.create(carla, beto))).toMatchObject(UNAVAILABLE);
    w.time = awakeAt + 30 * MINUTE;
    expect(only(await w.create(carla, beto)).state).toBe('sent');
  });

  test('6 a day among everybody, also without saying why', async () => {
    const w = start();
    const beto = await w.person('Beto');
    for (let n = 0; n < 7; n++) {
      const friend = await w.person(`Friend ${n}`);
      await w.link(friend, beto);
      const result = only(await w.create(friend, beto));
      expect(result.state, String(n)).toBe(n < 6 ? 'sent' : 'unavailable');
      expect(result.reason).toBeNull();
    }
  });

  test('alarms at a time: 10 minutes apart, 3 for the same day and 5 waiting', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const at = async (date: string, time: string) => {
      const r = only(await w.create(ana, beto, { kind: 'at', date, local_time: time }));
      return r.reason ?? r.state;
    };
    expect(await at('2026-12-31', '07:00')).toBe('sent');
    expect(await at('2026-12-31', '07:09')).toBe('too_close');
    expect(await at('2026-12-31', '07:10')).toBe('sent');
    expect(await at('2026-12-31', '07:20')).toBe('sent');
    expect(await at('2026-12-31', '08:00')).toBe('limit_reached');
    expect(await at('2027-01-01', '07:00')).toBe('sent');
    expect(await at('2027-01-02', '07:00')).toBe('sent');
    expect(await at('2027-01-03', '07:00')).toBe('limit_reached');
    expect(await at('2026-12-30', '06:40')).toBe('in_past');
  });
});

describe('S8: the permission expires (D8)', () => {
  test('after 90 days without use, with a notice 7 days before only for whoever receives', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    await w.advance(0);
    // The one from accepting the invitation.
    const told = w.pushesTo(ana).length;
    await w.advance(83 * DAY - 1);
    expect((await beto.sync()).notices).toEqual([]);
    await w.advance(1);
    expect((await beto.sync()).notices.map((n) => n.kind)).toEqual(['grant_expiring']);
    expect((await ana.sync()).notices).toEqual([]);
    expect(w.pushesTo(ana)).toHaveLength(told);
    await w.advance(7 * DAY - 1);
    // One tap, without a key, while it is alive.
    await beto.call('renewGrant', { params: { person: ana.person } });
    await w.advance(90 * DAY);
    expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
    await expect(beto.call('renewGrant', { params: { person: ana.person } })).rejects.toThrow('approval_required');
  }, 60_000);

  test('using it renews it, and the phone knows', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    await w.advance(80 * DAY);
    // The day after the old expiry: the phone must not refuse it with its old copy.
    const date = new Date(w.time + 20 * DAY).toISOString().slice(0, 10);
    const { alarm } = only(await w.create(ana, beto, { kind: 'at', date, local_time: '07:00' }));
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm!.alarm)).toBe('stored');
    await w.advance(Date.parse(`${date}T12:00:01Z`) - w.time);
    expect(beto.sounding).toEqual([alarm!.alarm]);
  }, 60_000);

  test('"only 24 hours" ends, even if it is used', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto, { lasts: '24h' });
    expect(only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '06:30' })).state).toBe('sent');
    // It would ring when the permission no longer exists.
    expect(only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '07:00' }))).toMatchObject(UNAVAILABLE);
    await expect(beto.call('renewGrant', { params: { person: ana.person } })).rejects.toThrow('approval_required');
    w.time += DAY;
    expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
  });
});

test('S9 and D19: in a group each one rings only if they authorized whoever set it, and only that person sees the results', async () => {
  const w = start();
  const [ana, beto, carla, dino] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla'), await w.person('Dino')];
  await w.link(ana, beto);
  await w.link(ana, carla);
  await w.link(beto, carla);
  const { group, results } = await w.create(ana, [beto, carla, dino]);
  expect(group).toMatch(/^[0-9a-f]{32}$/);
  expect(results.map((r) => r.state)).toEqual(['sent', 'sent', 'unavailable']);
  await w.advance(SECOND);
  expect([beto, carla, dino].map((p) => p.sounding.length)).toEqual([1, 1, 0]);
  beto.stop();
  await w.advance(0);
  expect((await ana.sync()).outgoing.map((o) => o.state).sort()).toEqual(['ringing', 'stopped']);
  expect((await beto.sync()).outgoing).toEqual([]);
  expect(JSON.stringify(await beto.sync())).not.toContain(group!);
});

test('an alarm for me too: nobody gives permission to themselves, but at night the web cannot make my phone ring', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  const { results } = await w.create(ana, [ana, beto], { kind: 'at', date: '2026-12-30', local_time: '07:00' });
  expect(results.map((r) => r.state)).toEqual(['sent', 'sent']);
  await w.advance(20 * MINUTE + SECOND);
  expect([ana.sounding.length, beto.sounding.length]).toEqual([1, 1]);
  const web = await w.browserOf(ana);
  expect(only(await w.create(web, ana, { kind: 'at', date: '2026-12-31', local_time: '03:00' })).state).toBe('awaiting_approval');
  expect(only(await w.create(ana, ana, { kind: 'at', date: '2026-12-31', local_time: '03:00' })).state).toBe('sent');
});

test('S15: whoever receives knows since when each person can wake them', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  expect((await linkOf(beto, ana.person)).i_allow).toMatchObject({ granted_at: T0, on_phone: true, suspended: false });
});

test('S28: "cut everything" pauses everybody, stops the alarms of others and closes the web sessions', async () => {
  const w = start();
  const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
  await w.link(ana, beto);
  await w.link(carla, beto);
  const web = await w.browserOf(beto);
  const alarms = [];
  for (const friend of [ana, carla]) alarms.push(only(await w.create(friend, beto, { kind: 'at', date: '2026-12-30', local_time: '08:00' })).alarm!.alarm);
  const ringing = only(await w.create(ana, beto)).alarm!.alarm;
  await w.advance(MINUTE);
  expect(beto.sounding).toEqual([ringing]);
  beto.cutAllHere();
  // At once and by itself, before asking the server for anything.
  expect(beto.sounding).toEqual([]);
  await beto.synchronize();
  await expect(web.call('sync')).rejects.toThrow('unauthorized');
  await w.advance(SECOND);
  expect(await w.state(ana, ringing)).toBe('stopped');
  await w.advance(2 * HOUR);
  expect(beto.truth.filter((f) => f.type === 'ringing').map((f) => f.alarm)).toEqual([ringing]);
  expect([await w.state(ana, alarms[0]!), await w.state(carla, alarms[1]!)]).toEqual(['unavailable', 'unavailable']);
  expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
  await expect(beto.call('resumeAll')).rejects.toThrow('approval_required');
  await beto.call('resumeAll', { approve: true });
  await w.advance(SECOND);
  expect(only(await w.create(ana, beto)).state).toBe('sent');
});

test('a pause ends by itself, and pausing again never shortens it', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  const params = { person: ana.person };
  await beto.call('pausePerson', { params, body: { until: w.time + HOUR } });
  await beto.call('pausePerson', { params, body: { until: w.time + MINUTE } });
  // For after the pause it is possible, for the middle it is not.
  expect(only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '07:39' }))).toMatchObject(UNAVAILABLE);
  expect(only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '07:50' })).state).toBe('sent');
  await w.advance(HOUR - 1);
  expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
  await w.advance(1);
  expect(only(await w.create(ana, beto)).state).toBe('sent');
});

describe('S38: signing in on a new phone suspends what that account could do to others', () => {
  test('until each friend confirms it with fingerprint or PIN', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '07:00' }));
    await w.advance(MINUTE);
    const fresh = w.phone();
    const o = { kind: 'android', label: 'New phone', zone: 'America/Lima', approval_key: fresh.key.publicKey, push: { kind: 'fid', id: fresh.push_id } };
    const { code, claim } = await fresh.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'android', label: 'New phone' } });
    expect(await fresh.call('claimLogin', { body: { ...o, code, claim } })).toEqual({ status: 'waiting' });
    await expect(ana.call('approveLogin', { body: { code } })).rejects.toThrow('approval_required');
    await ana.call('approveLogin', { body: { code }, approve: true });
    fresh.enter((await fresh.call<{ session: Parameters<typeof fresh.enter>[0] }>('claimLogin', { body: { ...o, code, claim } })).session);
    // The approval was collected: it does not serve for another one.
    await expect(fresh.call('claimLogin', { body: { ...o, code, claim } })).rejects.toThrow('invalid_code');
    w.phones.push(fresh);
    await w.advance(MINUTE);
    expect(only(await w.create(fresh, beto))).toMatchObject(UNAVAILABLE);
    expect(await w.state(fresh, alarm!.alarm)).toBe('unavailable');
    expect((await beto.sync()).notices.map((n) => n.kind)).toEqual(['person_changed_phone']);
    await expect(beto.call('trustPerson', { params: { person: ana.person } })).rejects.toThrow('approval_required');
    await beto.call('trustPerson', { params: { person: ana.person }, approve: true });
    await w.advance(SECOND);
    expect(only(await w.create(fresh, beto)).state).toBe('sent');
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
  });

  test('from then on only the new phone rings, and the old one forgets what it had', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await w.link(ana, beto);
    const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '08:00' }));
    await w.advance(MINUTE);
    const fresh = w.phone();
    const { code, claim } = await fresh.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'android', label: 'New' } });
    await beto.call('approveLogin', { body: { code }, approve: true });
    const { session } = await fresh.call<{ session: Parameters<typeof fresh.enter>[0] }>('claimLogin', {
      body: { kind: 'android', label: 'New', zone: 'America/Lima', approval_key: fresh.key.publicKey, push: { kind: 'fid', id: fresh.push_id }, code, claim },
    });
    fresh.enter(session);
    // What the old phone confirmed no longer counts.
    expect(await w.state(ana, alarm!.alarm)).toBe('sent');
    await fresh.synchronize();
    w.phones.push(fresh);
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm!.alarm)).toBe('stored');
    await w.advance(2 * HOUR);
    expect(fresh.truth.some((f) => f.type === 'ringing')).toBe(true);
    expect(beto.truth.some((f) => f.type === 'ringing')).toBe(false);
  });
});

test('S45: blocking prevents waking, writing and inviting again, by any means', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  await beto.call('blockPerson', { params: { person: ana.person } });
  expect(only(await w.create(ana, beto))).toMatchObject(UNAVAILABLE);
  expect(only(await w.create(ana, beto, { kind: 'at', date: '2026-12-31', local_time: '07:00' }, { text: 'wake up' }))).toMatchObject(UNAVAILABLE);
  const inviteOf = async (p: typeof ana) => (await p.call<{ link: { secret: string } }>('createInvite')).link.secret;
  const fromAna = await inviteOf(ana);
  const fromBeto = await inviteOf(beto);
  for (const [who, secret] of [[beto, fromAna], [ana, fromBeto]] as const) {
    await expect(who.call('seeInvite', { body: { secret } })).rejects.toThrow('invalid_code');
    await expect(who.call('acceptInvite', { body: { secret, grant: null } })).rejects.toThrow('invalid_code');
  }
  expect((await beto.sync()).blocked).toEqual([{ person: ana.person, name: 'Ana', since: w.time }]);
  await beto.call('unblockPerson', { params: { person: ana.person }, approve: true });
  expect(await ana.call('seeInvite', { body: { secret: fromBeto } })).toMatchObject({ name: 'Beto' });
});

describe('D63: unblocking from the web', () => {
  const blockedBy = async (w: World, who: Phone | Client): Promise<Record<string, string>> => {
    const eva = await w.person('Eva');
    const { link } = await who.call<{ link: { secret: string } }>('createInvite');
    await eva.call('acceptInvite', { body: { secret: link.secret, grant: null } });
    await who.call('blockPerson', { params: { person: eva.person } });
    return { person: eva.person };
  };

  test('an account that only uses the web can: nobody can wake it', async () => {
    const w = start();
    const web = await w.webPerson('Diego');
    const params = await blockedBy(w, web);
    await web.call('unblockPerson', { params });
    expect((await web.sync()).blocked).toEqual([]);
    await expect(web.call('unblockPerson', { params })).rejects.toThrow('not_found');
  });

  test('with a phone it cannot, nor by closing the session of the phone first', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const web = await w.browserOf(beto);
    const params = await blockedBy(w, beto);
    await expect(web.call('unblockPerson', { params })).rejects.toThrow('phone_only');
    await web.call('closeDevice', { params: { device: beto.device } });
    await expect(web.call('unblockPerson', { params })).rejects.toThrow('phone_only');
    for (let hours = 0; hours < 24; hours += 8) {
      w.time += 8 * HOUR;
      await web.sync();
    }
    await web.call('unblockPerson', { params });
  });
});

test('a short pause on the phone does not cut short "cut everything" nor a longer pause', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  const { alarm } = only(await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '23:00' }));
  await w.advance(MINUTE);
  w.offline.add(beto);
  beto.pauseAllHere(w.time + DAY);
  beto.pauseAllHere(w.time + HOUR);
  expect(beto.allPausedUntil).toBe(w.time + DAY);
  beto.cutAllHere();
  beto.pauseAllHere(w.time + HOUR);
  expect(beto.allPausedUntil).toBeGreaterThan(w.time + 365 * DAY);
  await w.advance(DAY);
  w.offline.delete(beto);
  beto.needsSync = true;
  await w.advance(SECOND);
  expect((await beto.sync()).me.paused).toEqual({ until: null });
  expect(beto.truth.some((f) => f.alarm === alarm!.alarm && f.type === 'ringing')).toBe(false);
});
