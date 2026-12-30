/** What was decided after the review of the server: D44 to D49 of docs/decisiones.md. D43 is in review.test.ts and D50 in repeat.test.ts. */
import { LIMITS, ROUTES } from '@wake/contract';
import type { Outgoing, RouteName } from '@wake/contract';
import { afterEach, describe, expect, test } from 'vitest';
import type { CallOptions, Client } from '../../tools/src/client.ts';
import type { Phone } from '../../tools/src/phone.ts';
import { PER_MINUTE } from '../src/front.ts';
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
async function couple(w: World, grant = {}): Promise<[Phone, Phone]> {
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto, grant);
  await w.advance(0);
  return [ana, beto];
}
const one = async (w: World, from: Client, to: Client, when?: Parameters<World['create']>[2], more = {}): Promise<Outgoing> => (await w.create(from, to, when, more)).results[0]!.alarm!;
const TOMORROW = { kind: 'at', date: '2026-12-31', local_time: '07:00' } as const;
const rings = (phone: Phone, alarm?: string) => phone.truth.filter((f) => f.type === 'ringing' && (!alarm || f.alarm === alarm)).length;
const bare = (value: unknown): string => JSON.stringify(value).replace(/[0-9a-f]{32}|[0-9a-f]{16}/g, 'id');

describe('D44 and S28: whatever restricts from anywhere also silences what is ringing', () => {
  const ways: Record<string, (from: Client, ana: Phone, w: World) => Promise<unknown>> = {
    'revoke': (from, ana) => from.call('revokeGrant', { params: { person: ana.person } }),
    'block': (from, ana) => from.call('blockPerson', { params: { person: ana.person } }),
    'remove the link': (from, ana) => from.call('removeLink', { params: { person: ana.person } }),
    'pause for a while': (from, ana, w) => from.call('pausePerson', { params: { person: ana.person }, body: { until: w.time + HOUR } }),
    'pause everybody': (from) => from.call('pauseAll', { body: { until: null } }),
    'cut everything': (from) => from.call('cutAll'),
  };
  const moments: Record<string, (w: World, beto: Phone) => Promise<unknown>> = {
    'in the middle of a round': (w) => w.advance(30 * SECOND),
    'in the silence between rounds': (w) => w.advance(2 * MINUTE + 10 * SECOND),
    'waiting for the second check': async (w, beto) => { await w.advance(30 * SECOND); beto.stop(); await w.advance(MINUTE); },
    'while it asks "are you still awake?"': async (w, beto) => { await w.advance(30 * SECOND); beto.stop(); await w.advance(5 * MINUTE + 20 * SECOND); },
  };
  for (const [way, act] of Object.entries(ways)) {
    test.each(Object.entries(moments))(`${way}, from the web, %s`, async (_moment, arrive) => {
      const w = start();
      const [ana, beto] = await couple(w);
      const web = await w.browserOf(beto);
      const { alarm } = await one(w, ana, beto);
      await arrive(w, beto);
      const before = rings(beto);
      expect(before).toBeGreaterThan(0);
      await act(web, ana, w);
      await w.advance(SECOND);
      expect(beto.sounding).toEqual([]);
      expect(await w.state(ana, alarm)).toBe('stopped');
      await w.advance(HOUR);
      expect(rings(beto)).toBe(before);
      expect(beto.truth.at(-1)!.type).toBe('stopped');
    });
  }

  test('without a network it goes on, and nobody claims that it was stopped; when the network comes back, it stops', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(beto);
    const { alarm } = await one(w, ana, beto);
    await w.advance(10 * SECOND);
    w.offline.add(beto);
    await web.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(20 * SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[alarm], 'ringing']);
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[], 'stopped']);
  });

  test('what does not say "stop" does not stop it: a narrower schedule, another friend, or my own alarm', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const carla = await w.person('Carla');
    await w.link(carla, beto);
    const web = await w.browserOf(beto);
    await one(w, ana, beto);
    await w.advance(10 * SECOND);
    await web.call('putGrant', { params: { person: ana.person }, body: { ...(await beto.sync()).links.find((l) => l.person === ana.person)!.i_allow!.settings, start_min: 600 } });
    await web.call('revokeGrant', { params: { person: carla.person } });
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
    beto.stop();
    await one(w, web, beto);
    await w.advance(SECOND);
    await web.call('pauseAll', { body: { until: null } });
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
  });

  test('the end of the permission does not stop what is already ringing', async () => {
    const w = start();
    const [ana, beto] = await couple(w, { lasts: '24h' });
    await w.advance(DAY - 30 * SECOND);
    const { alarm } = await one(w, ana, beto);
    await w.advance(10 * SECOND);
    expect(beto.sounding).toEqual([alarm]);
    await w.advance(40 * SECOND);
    beto.needsSync = true;
    await w.advance(SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[alarm], 'ringing']);
  });

  test('a session closed from the web silences it, and it is not told as if someone had stopped it', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(beto);
    const { alarm } = await one(w, ana, beto);
    await w.advance(10 * SECOND);
    await web.call('closeDevice', { params: { device: beto.device } });
    await w.advance(SECOND);
    expect(beto.sounding).toEqual([]);
    expect(await w.state(ana, alarm)).toBe('ringing');
    await w.advance(5 * MINUTE);
    expect(await w.state(ana, alarm)).toBe('unconfirmed');
  });
});

test('D45: trying alarms minute by minute does not tell when somebody woke up', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const carla = await w.person('Carla');
  await w.link(carla, beto);
  const { alarm } = await one(w, ana, beto);
  await w.advance(SECOND);
  beto.stop();
  beto.awake(alarm);
  await w.advance(2 * MINUTE);
  for (const minute of [45, 55]) {
    expect((await w.create(carla, beto, { kind: 'at', date: '2026-12-30', local_time: `06:${minute}` })).results[0]!.state, String(minute)).toBe('sent');
  }
  // "Wake now" does wait, without saying why.
  expect((await w.create(carla, beto)).results[0]).toMatchObject({ state: 'unavailable', reason: null });
});

describe('D46: cancelling while it can still ring again', () => {
  test('after "stopped", the answer and what follows are the same whether they stopped it or silenced it', async () => {
    const seen: string[][] = [];
    for (const how of ['stop', 'silence']) {
      const w = start();
      const [ana, beto] = await couple(w);
      const live = w.live(ana);
      const { alarm } = await one(w, ana, beto);
      await w.advance(10 * SECOND);
      if (how === 'stop') beto.stop();
      else {
        beto.silenceHere(ana.person, w.time + 8 * HOUR);
        beto.needsSync = true;
      }
      await w.advance(MINUTE);
      const looks = [];
      const response = await ana.raw('cancelAlarm', { params: { alarm } });
      looks.push([response.status, await response.json()]);
      looks.push(await ana.sync());
      for (let n = 0; n < 5; n++) {
        await w.advance(SECOND);
        looks.push(await ana.sync(), await ana.call('seeCard', { params: { person: beto.person } }));
      }
      const again = await ana.raw('cancelAlarm', { params: { alarm } });
      looks.push([again.status, await again.json()], live, w.pushesTo(ana));
      seen.push(looks.map(bare));
      expect(await w.state(ana, alarm)).toBe('cancelled');
      await w.advance(HOUR);
      expect(rings(beto)).toBe(1);
    }
    expect(seen[1]).toEqual(seen[0]);
    expect(seen[0]![0]).toContain('"state":"cancel_pending"');
  });

  test('without a network it is only pending: it rings again and it is told', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    await w.advance(10 * SECOND);
    beto.stop();
    await w.advance(SECOND);
    w.offline.add(beto);
    expect((await ana.call<{ alarm: Outgoing }>('cancelAlarm', { params: { alarm } })).alarm.state).toBe('cancel_pending');
    await w.advance(7 * MINUTE);
    expect([rings(beto), await w.state(ana, alarm)]).toEqual([2, 'cancel_pending']);
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[], 'cancelled']);
  });

  test('after "it had to ring": the phone, which had no network, is silenced also past the 10 minutes', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(MINUTE);
    w.offline.add(beto);
    await w.advance(lima('2026-12-31T07:00:10') - w.time);
    beto.stop();
    // Second check: it rings again at 07:06, and this is its second round.
    await w.advance(10 * MINUTE + 30 * SECOND);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[alarm], 'unconfirmed']);
    await ana.call('cancelAlarm', { params: { alarm } });
    expect(await w.state(ana, alarm)).toBe('cancel_pending');
    w.offline.delete(beto);
    await w.advance(MINUTE);
    expect([beto.sounding, await w.state(ana, alarm)]).toEqual([[], 'cancelled']);
  });

  test('when it cannot ring any more, it is over', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    await w.advance(SECOND);
    w.offline.add(beto);
    await w.advance(LIMITS.startWindowMs + LIMITS.longestRingMs);
    await expect(ana.call('cancelAlarm', { params: { alarm } })).rejects.toThrow('finished');
    w.offline.delete(beto);
    await w.advance(SECOND);
    const second = await one(w, beto, beto);
    await w.advance(SECOND);
    beto.awake(second.alarm);
    await w.advance(SECOND);
    await expect(beto.call('cancelAlarm', { params: { alarm: second.alarm } })).rejects.toThrow('finished');
  });
});

test('D47: from the web, 5 alarms for oneself waiting at most, and with one less there is room again', async () => {
  const w = start();
  const [, beto] = await couple(w);
  const web = await w.browserOf(beto);
  const all = [];
  for (let n = 0; n < 8; n++) all.push((await w.create(web, beto, { ...TOMORROW, local_time: `1${n}:00` })).results[0]!);
  expect(all.map((r) => r.reason ?? r.state)).toEqual([...Array<string>(5).fill('sent'), ...Array<string>(3).fill('limit_reached')]);
  // Editing one of them is not one more.
  await w.advance(SECOND);
  await web.call('updateAlarm', { params: { alarm: all[0]!.alarm!.alarm }, body: { base_rev: 1, date: TOMORROW.date, local_time: '09:00' } });
  await web.call('cancelAlarm', { params: { alarm: all[1]!.alarm!.alarm } });
  await w.advance(SECOND);
  expect((await w.create(web, beto, TOMORROW)).results[0]!.state).toBe('sent');
});

describe('D48: limit of rows written in a day', () => {
  /** The real one takes minutes to reach. cost.test.ts compares it with a normal day and with a very heavy one. */
  const LIMIT = 200;
  const settings = { start_min: 0, end_min: 1440, now_per_day: 1, alarms_per_day: 1 };
  /** Somebody with a stolen web session, or a page with a bug, that asks for the same thing without end. */
  const NOISE = (ana: Phone, beto: Phone): Partial<Record<RouteName, (n: number) => CallOptions>> => ({
    updateMe: (n) => ({ body: { name: `Beto ${n}` } }), createInvite: () => ({}), seeInvite: () => ({ body: { secret: 'AAAA-AAAA' } }),
    createAlarm: (n) => ({ body: { kind: 'now', request_id: `noise-noise-noise-${n}`, to: [beto.person] } }),
    putGrant: (n) => ({ params: { person: ana.person }, body: { ...settings, end_min: 1400 - (n % 3) } }),
    pausePerson: (n) => ({ params: { person: ana.person }, body: { until: 1.9e12 + n } }), pauseAll: (n) => ({ body: { until: 1.9e12 + n } }),
    startApproval: () => ({}), sync: () => ({}), listDevices: () => ({}), seeCard: () => ({ params: { person: ana.person } }),
    revokeGrant: () => ({ params: { person: ana.person } }), cutAll: () => ({}),
  });

  test('no route can be used to go on writing without end', async () => {
    const w = start({ rowsPerDay: LIMIT });
    const [ana, beto] = await couple(w, settings);
    const rows = () => w.server.inspect(beto.person)!.rowsWritten;
    const report: string[] = [];
    for (const [name, make] of Object.entries(NOISE(ana, beto)) as [RouteName, (n: number) => CallOptions][]) {
      w.time = (Math.floor(w.time / DAY) + 1) * DAY;
      const from = ROUTES[name].auth === 'android' || name === 'cutAll' ? beto : await w.browserOf(beto);
      const before = rows();
      // As fast as the entrance allows. In the last minutes it has to have stopped.
      const minutes: number[] = [];
      for (let sent = 0; minutes.length < 8 && (minutes.length < 2 || minutes.at(-1)! > 0);) {
        const now = rows();
        w.time += MINUTE;
        for (let n = 0; n < PER_MINUTE.person; n++) await from.raw(name, make(sent++));
        await w.server.settled();
        minutes.push(rows() - now);
      }
      report.push(`${name} ${minutes.join('+')}`);
      expect(rows() - before, name).toBeLessThan(LIMIT * 1.5);
      // A new challenge each minute, which is needed to approve: deleting one and writing another.
      expect(minutes.at(-1), name).toBeLessThanOrEqual(name === 'startApproval' ? 3 : 0);
    }
    if (process.env.REPORT) console.log(report.join(', '));
  });

  test('past the limit, everything that protects still works, and so does what the phone says', async () => {
    const w = start({ rowsPerDay: LIMIT });
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const always = { start_min: 0, end_min: 1440 };
    await w.link(ana, beto, always, always);
    const web = await w.browserOf(beto);
    const mine = await one(w, web, ana, TOMORROW);
    await one(w, ana, beto);
    await w.advance(SECOND);
    const other = await one(w, ana, beto, TOMORROW);
    await w.advance(SECOND);
    let n = 0;
    while ((await web.raw('updateMe', { body: { name: `Beto ${n++}` } })).status === 200) expect(n).toBeLessThan(3000);
    const refused = await web.raw('createAlarm', { body: { kind: 'now', request_id: 'past-the-limit-01', to: [beto.person] } });
    expect([refused.status, await refused.json()]).toEqual([429, { error: 'rate_limited' }]);
    // It says when: at the change of day, UTC.
    expect(w.time + Number(refused.headers.get('retry-after')) * 1000).toBeGreaterThanOrEqual((Math.floor(w.time / DAY) + 1) * DAY);

    beto.stop();
    await w.advance(SECOND);
    expect((await ana.sync()).outgoing.map((o) => o.state).sort()).toEqual(['stopped', 'stored']);
    await web.call('cancelAlarm', { params: { alarm: mine.alarm } });
    await web.call('declineAlarm', { params: { alarm: other.alarm } });
    await web.call('pausePerson', { params: { person: ana.person }, body: { until: w.time + HOUR } });
    await web.call('pauseAll', { body: { until: w.time + HOUR } });
    // With the fingerprint nothing is held back: the owner is there.
    await beto.call('resumeAll', { approve: true });
    await beto.call('resumePerson', { params: { person: ana.person }, approve: true });
    await w.advance(SECOND);
    // Others can still wake this person.
    const third = (await w.create(ana, beto, { ...TOMORROW, local_time: '10:00' })).results[0]!;
    await w.advance(SECOND);
    expect(await w.state(ana, third.alarm!.alarm)).toBe('stored');
    await web.call('revokeGrant', { params: { person: ana.person } });
    await web.call('blockPerson', { params: { person: ana.person } });
    await web.call('cutAll');
    // Waking up another process does not forget the count.
    w.server.forgetMemory();
    expect((await beto.raw('createInvite')).status).toBe(429);
    w.time = (Math.floor(w.time / DAY) + 1) * DAY;
    expect((await beto.raw('createInvite')).status).toBe(200);
  });
});

describe('D49', () => {
  test('`expires_at` only limits the first start: the second check rings 12 minutes later', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    for (let n = 0; n < 2; n++) {
      await w.advance(SECOND);
      beto.stop();
      await w.advance(6 * MINUTE);
    }
    expect(w.time).toBeGreaterThan(beto.alarms.get(alarm)!.expires_at);
    expect(beto.sounding).toEqual([alarm]);
  });

  test('"wake now" without a network fails at once, and nothing rings when it comes back', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.offline.add(ana);
    await expect(w.create(ana, beto)).rejects.toThrow('no network');
    await w.advance(MINUTE);
    w.offline.delete(ana);
    ana.needsSync = true;
    await w.advance(HOUR);
    expect([rings(beto), (await ana.sync()).outgoing]).toEqual([0, []]);
  });

  test('a pause with an end only drops what is before that end, also from the web', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(beto);
    const [early, late] = [await one(w, ana, beto, TOMORROW), await one(w, ana, beto, { ...TOMORROW, local_time: '08:00' })];
    await w.advance(MINUTE);
    await web.call('pausePerson', { params: { person: ana.person }, body: { until: lima('2026-12-31T07:30:00') } });
    await w.advance(MINUTE);
    expect([await w.state(ana, early.alarm), await w.state(ana, late.alarm)]).toEqual(['unavailable', 'stored']);
    await w.advance(lima('2026-12-31T08:00:01') - w.time);
    expect([rings(beto, early.alarm), rings(beto, late.alarm)]).toEqual([0, 1]);
  });
});

test('an alarm 60 days ahead asks FCM for 4 weeks at most: with more, Google refuses the message', async () => {
  const { FcmV1Sender, readServiceAccount } = await import('../src/push.ts');
  const { fakeServiceAccount } = await import('../../tools/src/fake-fcm.ts');
  const asked: string[] = [];
  const push = new FcmV1Sender(readServiceAccount(fakeServiceAccount('http://google')), {
    now: () => 0,
    fetch: (async (url: string, init: RequestInit) => {
      if (url.endsWith('/token')) return Response.json({ access_token: 'x', expires_in: 3600 });
      asked.push((JSON.parse(String(init.body)) as { message: { android: { ttl: string } } }).message.android.ttl);
      return Response.json({});
    }) as typeof fetch,
  });
  await push.send({ target: { kind: 'fid', id: 'phone-1' }, data: { type: 'sync', v: '1', seq: '1', server_time: '1' }, ttlMs: 60 * DAY, urgent: true });
  expect(asked).toEqual(['2419200s']);
});

describe('D60: the phone asks once before refusing for lack of permission', () => {
  /** Ana confirms the link and wakes at once. What reaches the phone of Beto is delivered by hand. */
  async function justLinked(w: World, more: Parameters<World['create']>[2] = {}): Promise<{ ana: Phone; beto: Phone; alarm: string; alarmFirst: () => void }> {
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
    const { link: { match } } = await beto.call<{ link: { match: number } }>('acceptInvite', { body: { secret: link.secret, grant: { start_min: 0, end_min: 1440 } }, approve: true });
    await ana.call('confirmLink', { params: { person: beto.person }, body: { match, grant: null } });
    await w.server.settled();
    const { alarm } = await one(w, ana, beto, more);
    await w.server.settled();
    const messages = w.fcm.take(beto.push_id).map((m) => m.data);
    return { ana, beto, alarm, alarmFirst: () => beto.receive(messages.find((d) => d.type === 'alarm')!) };
  }

  test.each([['wake now', {}], ['at a time', TOMORROW]] as const)('%s, right after confirming the link: it is kept', async (_name, when) => {
    const w = start();
    const { ana, beto, alarm, alarmFirst } = await justLinked(w, when);
    alarmFirst();
    // Until it knows, it neither rings nor tells anything.
    expect([beto.queue, beto.sounding, beto.needsSync]).toEqual([[], [], true]);
    beto.tick();
    expect(beto.sounding).toEqual([]);
    await w.advance(SECOND);
    expect(beto.truth.map((f) => f.type)).not.toContain('refused');
    expect(await w.state(ana, alarm)).toBe('kind' in when ? 'stored' : 'ringing');
  });

  test('without a network it refuses, and it never rings', async () => {
    const w = start();
    const { ana, beto, alarm, alarmFirst } = await justLinked(w);
    alarmFirst();
    w.offline.add(beto);
    await expect(beto.synchronize()).rejects.toThrow('no network');
    expect(beto.truth.map((f) => [f.type, f.reason])).toEqual([['refused', 'no_permission']]);
    w.offline.delete(beto);
    await w.advance(HOUR);
    expect([rings(beto), await w.state(ana, alarm)]).toEqual([0, 'unavailable']);
  });

  test('an answer that was already on its way knows nothing about it: it asks again', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const old = await beto.sync();
    await beto.call('putGrant', { params: { person: ana.person }, body: { start_min: 0, end_min: 1440 }, approve: true });
    beto.grants.clear();
    await one(w, ana, beto);
    await w.server.settled();
    const real = beto.sync;
    beto.receive(w.fcm.take(beto.push_id).map((m) => m.data).find((d) => d.type === 'alarm')!);
    beto.sync = async () => old;
    await beto.synchronize();
    expect([beto.needsSync, beto.queue, beto.sounding]).toEqual([true, [], []]);
    beto.sync = real;
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
  });

  test('revoked while it asks: it is refused', async () => {
    const w = start();
    const { ana, beto, alarm, alarmFirst } = await justLinked(w);
    alarmFirst();
    const web = await w.browserOf(beto);
    await web.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(HOUR);
    expect([rings(beto), await w.state(ana, alarm)]).toEqual([0, 'unavailable']);
  });

  test('also when the permission was wider than the copy: just resumed, or with another schedule', async () => {
    for (const how of ['resumed', 'schedule'] as const) {
      const w = start();
      const [ana, beto] = await couple(w, how === 'schedule' ? { start_min: 720, end_min: 780 } : {});
      if (how === 'resumed') beto.silenceHere(ana.person, w.time + DAY);
      await beto.synchronize();
      const params = { person: ana.person };
      await (how === 'resumed' ? beto.call('resumePerson', { params, approve: true }) : beto.call('putGrant', { params, body: { start_min: 0, end_min: 1440 }, approve: true }));
      await w.server.settled();
      const { alarm } = await one(w, ana, beto);
      await w.server.settled();
      beto.receive(w.fcm.take(beto.push_id).map((m) => m.data).find((d) => d.type === 'alarm')!);
      expect(beto.queue, how).toEqual([]);
      await w.advance(SECOND);
      expect(await w.state(ana, alarm), how).toBe('ringing');
    }
  });

  test('if it dies while asking, nothing was confirmed and the server sends it again', async () => {
    const w = start();
    const { ana, beto, alarm, alarmFirst } = await justLinked(w);
    alarmFirst();
    beto.restart();
    beto.needsSync = false;
    await w.advance(MINUTE);
    expect([rings(beto) > 0, await w.state(ana, alarm)]).toEqual([true, 'ringing']);
  });
});
