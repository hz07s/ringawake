import type { Outgoing } from '@wake/contract';
import { afterEach, describe, expect, test, vi } from 'vitest';
import type { Client } from '../../tools/src/client.ts';
import type { Phone } from '../../tools/src/phone.ts';
import { TABLES } from '../src/core.ts';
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
/** What changes from one run to another and means nothing. */
const bare = (value: unknown): string => JSON.stringify(value).replace(/[0-9a-f]{32}|[0-9a-f]{16}/g, 'id');

test('S17: whoever sets the alarm only gets the closed list of fields, without the hours of what happened', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const live = w.live(ana);
  const { alarm } = await one(w, ana, beto, undefined, { text: 'your exam' });
  await w.advance(13 * SECOND);
  beto.stop();
  await w.advance(7 * SECOND);
  beto.awake(alarm);
  await w.advance(SECOND);
  const seen = (await w.see(ana, alarm))!;
  expect(Object.keys(seen).sort()).toEqual(['alarm', 'at', 'date', 'group', 'has_text', 'kind', 'local_time', 'repeat', 'rev', 'state', 'to']);
  expect(seen.state).toBe('awake');
  // `at` is the time it was asked for; nothing says when it was stopped.
  expect(seen.at).toBe(w.time - 21 * SECOND);
  const link = (await ana.sync()).links[0]!;
  expect(Object.keys(link).sort()).toEqual(['i_allow', 'match', 'match_options', 'name', 'person', 'since', 'state', 'they_allow']);
  expect(Object.keys(await ana.call('seeCard', { params: { person: beto.person } }) as object).sort()).toEqual(['now_left', 'ready']);
  const told = JSON.stringify([live, w.pushesTo(ana), await ana.sync()]);
  expect(told).not.toMatch(/scheduled_for|until|event/);
  for (const f of beto.truth) if (f.time !== seen.at) expect(told, f.type).not.toMatch(new RegExp(`(?<!"server_time":"?)${f.time}`));
  // Live: in order and without inventing anything.
  expect(live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []))).toEqual(['ringing', 'stopped', 'awake']);
});

describe('S18: pause, block, revocation, expiry and a phone without permissions give the same answer', () => {
  const cases: Record<string, (w: World, ana: Phone, beto: Phone) => Promise<void>> = {
    paused: (_w, ana, beto) => beto.call('pausePerson', { params: { person: ana.person }, body: { until: null } }),
    'everybody paused': (_w, _ana, beto) => beto.call('pauseAll', { body: { until: null } }),
    blocked: (_w, ana, beto) => beto.call('blockPerson', { params: { person: ana.person } }),
    revoked: (_w, ana, beto) => beto.call('revokeGrant', { params: { person: ana.person } }),
    unlinked: (_w, ana, beto) => beto.call('removeLink', { params: { person: ana.person } }),
    expired: async () => {},
    'without permissions on the phone': (_w, _ana, beto) => beto.call('updateDevice', { body: { ready: false } }),
  };

  test.each([['inside the schedule', '2026-12-31T08:00:00'], ['outside the schedule', '2026-12-31T23:00:00']])('%s', async (_name, time) => {
    const seen = new Map<string, string>();
    for (const [name, act] of Object.entries(cases)) {
      const w = start();
      const [ana, beto] = await couple(w, name === 'expired' ? { lasts: '24h' } : {});
      w.time = lima(time);
      await beto.sync();
      await act(w, ana, beto);
      await w.server.settled();
      const card = await ana.call<{ ready: boolean }>('seeCard', { params: { person: beto.person } });
      // The only difference allowed: "Ready" is about the phone (D28, section 4.1), and says nothing of a decision.
      expect(card.ready).toBe(!name.startsWith('without'));
      const answers = [];
      for (const when of [undefined, { kind: 'at', date: '2027-01-02', local_time: '07:00' }, { kind: 'at', date: '2027-01-02', local_time: '03:00' }] as const) {
        const response = await ana.raw('createAlarm', { body: { kind: 'now', ...when, request_id: 'request-0123456789', to: [beto.person], text: 'x', ...(when && { request_id: `request-${when.local_time.replace(':', '')}-00000` }) } });
        answers.push([response.status, [...response.headers].sort(), await response.json()]);
      }
      const { seq: _seq, links, ...rest } = await ana.sync();
      seen.set(name, bare([answers, { ...card, ready: null }, rest, links.map((l) => ({ ...l, since: 0 })), w.pushesTo(ana, 'notice'), w.pushesTo(ana, 'status')]));
    }
    const [first] = seen.values();
    for (const [name, text] of seen) expect(text, name).toBe(first);
    expect(first).toContain(time.includes('T08') ? '"state":"unavailable","reason":null' : '"reason":"outside_schedule"');
  });

  test('an alarm that was already set changes in the same way whatever the reason', async () => {
    const seen = new Map<string, string>();
    for (const name of ['paused', 'blocked', 'revoked', 'unlinked', 'declined', 'refused by the phone']) {
      const w = start();
      const [ana, beto] = await couple(w);
      const { alarm } = await one(w, ana, beto, TOMORROW);
      if (name === 'refused by the phone') await w.refuseAlone(beto);
      await w.advance(MINUTE);
      if (name === 'declined') await beto.call('declineAlarm', { params: { alarm } });
      else if (name in cases) await cases[name]!(w, ana, beto);
      await w.advance(MINUTE);
      const { seq: _seq, ...rest } = await ana.sync();
      seen.set(name, bare(rest));
    }
    const [first] = seen.values();
    for (const [name, text] of seen) expect(text, name).toBe(first);
  });
});

test('S18: the refusal also costs the same work, so it takes the same time', async () => {
  // Timing it would fail by chance. What takes time is counted: calls between objects, queries and rows written.
  const ways: Record<string, (ana: Phone, beto: Phone) => Promise<unknown>> = {
    paused: (ana, beto) => beto.call('pausePerson', { params: { person: ana.person }, body: { until: null } }),
    'everybody paused': (_ana, beto) => beto.call('pauseAll', { body: { until: null } }),
    blocked: (ana, beto) => beto.call('blockPerson', { params: { person: ana.person } }),
    revoked: (ana, beto) => beto.call('revokeGrant', { params: { person: ana.person } }),
    unlinked: (ana, beto) => beto.call('removeLink', { params: { person: ana.person } }),
    expired: async () => {},
    'without permissions on the phone': (_ana, beto) => beto.call('updateDevice', { body: { ready: false } }),
  };
  const work = new Map<string, { calls: string[]; rows: number[] }>();
  const lookups: number[] = [];
  const report: string[] = [];
  for (const [name, act] of Object.entries(ways)) {
    const calls: string[] = [];
    const w = start({ breakCall: (person, type) => { calls.push(`${type} to ${person === beto?.person ? 'beto' : 'ana'}`); return false; } });
    let beto: Phone | undefined;
    const ana = await w.person('Ana');
    beto = await w.person('Beto');
    await w.link(ana, beto, name === 'expired' ? { lasts: '24h' } : {});
    await w.advance(0);
    w.time = lima('2026-12-31T08:00:00');
    await beto.sync();
    await act(ana, beto);
    await w.server.settled();
    await w.create(ana, beto);
    const dbs = [ana, beto].map((p) => w.server.inspect(p.person)!.db);
    let queries = 0;
    for (const db of dbs) {
      const real = db.query.bind(db);
      db.query = (...o) => { queries++; return real(...o); };
    }
    calls.length = 0;
    const before = dbs.map((db) => db.written);
    const took: number[] = [];
    const seen = [];
    for (let n = 0; n < 15; n++) {
      queries = 0;
      const start = performance.now();
      await w.create(ana, beto);
      took.push(performance.now() - start);
      await w.server.settled();
      seen.push(queries);
    }
    work.set(name, { calls: [...calls], rows: dbs.map((db, i) => db.written - before[i]!) });
    lookups.push(seen.at(-1)!);
    report.push(`${name} ${took.sort((a, b) => a - b)[7]!.toFixed(2)} ms, ${seen.at(-1)} queries`);
  }
  if (process.env.REPORT) console.log(report.join('\n'));
  const [first] = work.values();
  for (const [name, o] of work) expect(o, name).toEqual(first);
  expect(first!.calls).toEqual(Array(15).fill('create_alarm to beto'));
  // Reading one more row by its key in the same machine is lost in the noise of any network. Many more would not be.
  expect(Math.max(...lookups) - Math.min(...lookups)).toBeLessThanOrEqual(10);
});

describe('S39: a cancellation while the creation is on its way', () => {
  const slowly = () => {
    const [reached, end] = [Promise.withResolvers<void>(), Promise.withResolvers<boolean>()];
    let armed = false;
    return {
      reached: reached.promise, arrive: () => end.resolve(false), arm: () => { armed = true; },
      breakCall: (_person: string, type: string) => {
        if (!armed || type !== 'create_alarm') return false;
        armed = false;
        reached.resolve();
        return { before: end.promise };
      },
    };
  };

  test.each([['wake now', undefined], ['at a time', TOMORROW]] as const)('%s: it waits for the creation, and then cancels', async (_name, when) => {
    const slow = slowly();
    const w = start({ breakCall: slow.breakCall });
    const [ana, beto] = await couple(w);
    slow.arm();
    const creating = w.create(ana, beto, when);
    await slow.reached;
    const { alarm } = (await ana.sync()).outgoing[0]!;
    const cancelling = ana.call('cancelAlarm', { params: { alarm } });
    slow.arrive();
    await Promise.all([creating, cancelling]);
    await w.advance(DAY);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toEqual([]);
  });

  test.each([['wake now', undefined], ['at a time', TOMORROW]] as const)('%s: the server of whoever set it dies, and the creation arrives after the cancellation', async (_name, when) => {
    const slow = slowly();
    const w = start({ breakCall: slow.breakCall });
    const [ana, beto] = await couple(w);
    slow.arm();
    const creating = w.create(ana, beto, when).catch(() => {});
    await slow.reached;
    w.server.forgetMemory();
    await creating;
    const { alarm } = (await ana.sync()).outgoing[0]!;
    await ana.call('cancelAlarm', { params: { alarm } });
    slow.arrive();
    await w.advance(DAY);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toEqual([]);
    expect(await w.state(ana, alarm)).not.toBe('stored');
  });
});

test('D29: "Silence" cannot be told from "Stop" by whoever sets the alarm', async () => {
  const seen: string[][] = [];
  for (const how of ['stop', 'silence']) {
    const w = start();
    const [ana, beto] = await couple(w);
    const live = w.live(ana);
    const { alarm } = await one(w, ana, beto);
    await w.advance(10 * SECOND);
    if (how === 'stop') beto.stop();
    else {
      beto.silenceHere(ana.person, lima('2026-12-31T05:00:00'));
      beto.needsSync = true;
    }
    const looks: string[] = [];
    // Until just before the phone would ask again. Looking and insisting at every moment.
    for (let n = 0; n < 9; n++) {
      await w.advance(30 * SECOND);
      const again = await w.create(ana, beto);
      expect(again.results[0]!.reason).toBe('too_soon');
      looks.push(bare([await ana.sync(), again, await ana.call('seeCard', { params: { person: beto.person } })]));
    }
    looks.push(bare([live, w.pushesTo(ana)]));
    seen.push(looks);
    expect(await w.state(ana, alarm)).toBe('stopped');
    // It really is silenced.
    await w.advance(2 * HOUR);
    expect(beto.truth.filter((f) => f.type === 'ringing').length > 1).toBe(how === 'stop');
  }
  expect(seen[1]).toEqual(seen[0]);
});

describe('S19 and D16: when they learn that an alarm will no longer ring', () => {
  test('nothing at the moment of revoking; the notice, at 21:00 of the evening before', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(MINUTE);
    const before = w.pushesTo(ana).length;
    await beto.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(10 * MINUTE);
    expect(w.pushesTo(ana).length).toBe(before);
    expect((await ana.sync()).notices).toEqual([]);
    // On the list it is already seen: it is not a silent failure.
    expect(await w.state(ana, alarm)).toBe('unavailable');
    await w.advance(lima('2026-12-30T21:00:00') - w.time - 1);
    expect((await ana.sync()).notices).toEqual([]);
    await w.advance(1);
    expect((await ana.sync()).notices.map((n) => [n.kind, n.alarm])).toEqual([['will_not_ring', alarm]]);
    expect(w.pushesTo(ana, 'notice')).toHaveLength(1);
    await w.advance(DAY);
    expect(w.pushesTo(ana, 'notice')).toHaveLength(1);
  });

  test('if that moment has passed, at once', async () => {
    const w = start({ start: lima('2026-12-30T21:30:00') });
    const [ana, beto] = await couple(w);
    await one(w, ana, beto, TOMORROW);
    await w.advance(5 * MINUTE);
    expect((await ana.sync()).notices).toEqual([]);
    await beto.call('revokeGrant', { params: { person: ana.person } });
    await w.advance(0);
    expect((await ana.sync()).notices.map((n) => n.kind)).toEqual(['will_not_ring']);
  });

  test('also if it never arrived to the phone, or nobody accepted it', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.offline.add(beto);
    await one(w, ana, beto, TOMORROW);
    await one(w, ana, beto, { ...TOMORROW, local_time: '03:00' });
    await w.advance(lima('2026-12-30T21:00:00') - w.time);
    expect((await ana.sync()).notices.map((n) => n.kind).sort()).toEqual(['not_stored_yet', 'still_waiting']);
  });
});

describe('S20: every attempt ends in something visible', () => {
  test('phone turned off: "it has not arrived" within a minute, on the screen and as a notification, and then "it will not ring"', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const live = w.live(ana);
    w.offline.add(beto);
    const { alarm } = await one(w, ana, beto);
    await w.advance(MINUTE - 1);
    expect(await w.state(ana, alarm)).toBe('sent');
    await w.advance(1);
    expect(await w.state(ana, alarm)).toBe('late');
    // Resent meanwhile: 0, 10, 25 and 45 seconds.
    expect(w.pushesTo(beto, 'alarm')).toHaveLength(4);
    await w.advance(9 * MINUTE);
    expect(await w.state(ana, alarm)).toBe('not_delivered');
    expect(live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []))).toEqual(['late', 'not_delivered']);
    expect(w.pushesTo(ana, 'status').map((m) => (m as { state: string }).state)).toEqual(['late', 'not_delivered']);
    // And it is true: when the phone comes back, it does not ring.
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(MINUTE);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toEqual([]);
  });

  test('the object of the receiver does not answer: it is also told, and it still rings if it comes back in time', async () => {
    let broken = false;
    const w = start({ breakCall: () => broken });
    const [ana, beto] = await couple(w);
    const quiet = vi.spyOn(console, 'error').mockImplementation(() => {});
    broken = true;
    const { alarm, state } = await one(w, ana, beto);
    expect(state).toBe('sent');
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm)).toBe('late');
    broken = false;
    await w.advance(5 * MINUTE);
    expect(beto.sounding).toEqual([alarm]);
    expect(await w.state(ana, alarm)).toBe('ringing');
    broken = true;
    const second = await one(w, beto, beto);
    await w.advance(11 * MINUTE);
    expect(await w.state(beto, second.alarm)).toBe('not_delivered');
    quiet.mockRestore();
  });

  test('it rang to the end and nobody stopped it: 3 rounds and it is told', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const live = w.live(ana);
    const { alarm } = await one(w, ana, beto);
    await w.advance(8 * MINUTE);
    expect(live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []))).toEqual(['ringing', 'paused_between_rounds', 'ringing', 'paused_between_rounds', 'ringing', 'no_answer']);
    expect(await w.state(ana, alarm)).toBe('no_answer');
    expect(beto.sounding).toEqual([]);
  });

  test('stopped is not awake: without an answer it rings again, twice at most (D12)', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    for (let ring = 0; ring < 3; ring++) {
      await w.advance(SECOND);
      expect(beto.sounding).toEqual([alarm]);
      beto.stop();
      await w.advance(6 * MINUTE);
    }
    await w.advance(HOUR);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toHaveLength(3);
    expect(await w.state(ana, alarm)).toBe('stopped');
  });
});

test('S20: the phone was turned off at the hour of the alarm: nobody claims that it rang, and later it is known why', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const { alarm } = await one(w, ana, beto, TOMORROW);
  await w.advance(MINUTE);
  w.off.add(beto);
  await w.advance(lima('2026-12-31T07:00:00') - w.time);
  expect(await w.state(ana, alarm)).toBe('stored');
  await w.advance(10 * MINUTE);
  expect(await w.state(ana, alarm)).toBe('unconfirmed');
  await w.advance(20 * MINUTE);
  w.off.delete(beto);
  beto.restart();
  await w.advance(SECOND);
  expect(beto.sounding).toEqual([]);
  expect(await w.state(ana, alarm)).toBe('not_rung');
});

test('S21: "ringing" only if the phone said so', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const live = w.live(ana);
  // It arrives and is kept, but the sound does not start and the phone goes silent.
  const { alarm } = await one(w, ana, beto);
  await w.server.settled();
  const [message] = w.fcm.take(beto.push_id);
  beto.receive(message!.data);
  await beto.upload();
  w.offline.add(beto);
  beto.alarms.clear();
  await w.advance(2 * MINUTE);
  expect(live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []))).toEqual(['stored', 'unconfirmed']);
  expect(await w.state(ana, alarm)).toBe('unconfirmed');
});

test('S22 and S44: the result is hidden after 2 hours and nothing is left after 24', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const { alarm } = await one(w, ana, beto, undefined, { text: 'your exam' });
  await w.advance(SECOND);
  beto.stop();
  beto.awake(alarm);
  await w.advance(0);
  await w.advance(2 * HOUR - 1);
  expect(await w.state(ana, alarm)).toBe('awake');
  await w.advance(1);
  expect(await w.state(ana, alarm)).toBeNull();
  await expect(ana.call('cancelAlarm', { params: { alarm } })).rejects.toThrow('not_found');
  await w.advance(22 * HOUR);
  for (const who of [ana, beto]) {
    const { db } = w.server.inspect(who.person)!;
    for (const table of ['alarms', 'outgoing', 'requests', 'outbox'] as const) expect([...db.query(`SELECT * FROM ${table}`)], table).toEqual([]);
  }
});

test('S44: the text leaves the server when the phone has it, and in any case 24 hours later', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const text = () => [...w.server.inspect(beto.person)!.db.query('SELECT text FROM alarms')].map((r) => r.text);
  await one(w, ana, beto, TOMORROW, { text: 'your exam' });
  expect(text()).toEqual(['your exam']);
  await w.advance(SECOND);
  expect(text()).toEqual([null]);
  expect([...beto.alarms.values()].map((a) => a.text)).toEqual(['your exam']);
  w.offline.add(beto);
  await one(w, ana, beto, { ...TOMORROW, local_time: '08:00' }, { text: 'the second one' });
  await w.advance(lima('2027-01-01T08:00:00') - w.time);
  expect(text()).not.toContain('the second one');
});

test('S44: the address of a phone is forgotten after 60 days without a signal, and invitations and challenges when they expire', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  await ana.call('createInvite');
  await beto.call('startApproval');
  w.offline.add(beto);
  await w.advance(DAY);
  expect([...w.server.inspect(ana.person)!.db.query('SELECT * FROM invites')]).toEqual([]);
  expect([...w.server.inspect(beto.person)!.db.query('SELECT * FROM challenges')]).toEqual([]);
  await w.advance(61 * DAY);
  expect([...w.server.inspect(beto.person)!.db.query('SELECT push FROM devices')]).toEqual([expect.objectContaining({ push: null })]);
});

describe('S33: neither twice nor late', () => {
  test('repeated and disordered messages ring once', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.fcm.trouble = { lose: 0, repeat: 1, delayMs: [0, 0], degrade: 0 };
    const { alarm } = await one(w, ana, beto);
    await w.advance(SECOND);
    beto.stop();
    const { data } = w.pushes.find((p) => p.data.type === 'alarm')!;
    beto.receive(data as unknown as Record<string, string>);
    await w.advance(MINUTE);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toHaveLength(1);
    beto.awake(alarm);
    beto.receive(data as unknown as Record<string, string>);
    await w.advance(10 * MINUTE);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toHaveLength(1);
  });

  test('one that arrives 11 minutes later does not ring, and whoever set it knows', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    await w.server.settled();
    const [message] = w.fcm.take(beto.push_id);
    w.offline.add(beto);
    await w.advance(11 * MINUTE);
    w.offline.delete(beto);
    beto.receive(message!.data);
    await w.advance(SECOND);
    expect(beto.truth.map((f) => [f.type, f.reason])).toEqual([['refused', 'expired']]);
    expect(await w.state(ana, alarm)).toBe('not_delivered');
  });

  test('a creation that arrives after its cancellation does not bring it back', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.server.settled();
    const [creation] = w.fcm.take(beto.push_id);
    await ana.call('cancelAlarm', { params: { alarm } });
    await w.advance(SECOND);
    beto.receive(creation!.data);
    await w.advance(DAY);
    expect(beto.truth.map((f) => f.type)).toEqual(['cancelled']);
  });
});

test('S44: the text is delivered once, and it stays on the phone when the alarm is accepted or changes its time', async () => {
  const w = start();
  const [ana, beto] = await couple(w, { mode: 'ask' });
  const { alarm } = await one(w, ana, beto, TOMORROW, { text: 'your exam' });
  await w.advance(MINUTE);
  expect(beto.alarms.get(alarm)).toMatchObject({ phase: 'asking', text: 'your exam' });
  await beto.call('acceptAlarm', { params: { alarm }, approve: true });
  await w.advance(MINUTE);
  expect(beto.alarms.get(alarm)).toMatchObject({ phase: 'stored', text: 'your exam' });

  await beto.call('putGrant', { params: { person: ana.person }, body: { start_min: 0, end_min: 1440 }, approve: true });
  await w.advance(MINUTE);
  const edit = async (text: object) => {
    const base_rev = (await w.see(ana, alarm))!.rev;
    await ana.call('updateAlarm', { params: { alarm }, body: { base_rev, date: TOMORROW.date, local_time: `07:0${base_rev}`, ...text } });
    await w.advance(MINUTE);
    return beto.alarms.get(alarm)!;
  };
  expect(await edit({})).toMatchObject({ rev: 3, local_time: '07:02', text: 'your exam' });
  expect(await edit({ text: 'the other exam' })).toMatchObject({ rev: 4, text: 'the other exam' });
  expect(await edit({ text: null })).toMatchObject({ rev: 5, text: null });
});

test('S34: the message of FCM carries neither names nor text, and it rings even if the server does not answer any more', async () => {
  const w = start();
  const [ana, beto] = [await w.person('NAME-OF-ANA'), await w.person('NAME-OF-BETO')];
  await w.link(ana, beto);
  await w.create(ana, beto, undefined, { text: 'TEXT-OF-THE-ALARM' });
  await one(w, ana, beto, TOMORROW, { text: 'TEXT-OF-THE-ALARM' });
  await w.server.settled();
  const messages = w.fcm.take(beto.push_id);
  w.offline.add(beto);
  for (const { data } of messages) beto.receive(data);
  await w.advance(SECOND);
  expect(beto.sounding).toHaveLength(1);
  expect(JSON.stringify(w.pushes)).not.toMatch(/NAME|TEXT/);
  for (const { data } of w.pushes) expect(new TextEncoder().encode(JSON.stringify(data)).length).toBeLessThan(1024);
});

describe('S37: the text is plain text of at most 140 characters', () => {
  test('HTML, scripts and links are only letters; control characters and direction tricks disappear', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const text = '<script>alert(1)</script> <b>x</b> https://evil.test \u202Eabc\u0000\n end';
    const created = await w.create(ana, beto, TOMORROW, { text });
    expect(JSON.stringify(created)).not.toContain('script');
    await w.advance(0);
    expect([...beto.alarms.values()][0]!.text).toBe('<script>alert(1)</script> <b>x</b> https://evil.test abc  end');
  });

  test('140 yes and 141 no, counting what a person counts as a character', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    expect((await w.create(ana, beto, TOMORROW, { text: '😴'.repeat(140) })).results[0]!.state).toBe('sent');
    await expect(w.create(ana, beto, { ...TOMORROW, local_time: '08:00' }, { text: 'a'.repeat(141) })).rejects.toThrow('bad_request');
  });

  test('whoever receives can refuse the text, and then it is not even kept', async () => {
    const w = start();
    const [ana, beto] = await couple(w, { allow_text: false });
    expect((await one(w, ana, beto, TOMORROW, { text: 'hello' })).has_text).toBe(false);
  });
});

describe('S39: cancelled only when the phone confirms it', () => {
  test('without a network: "it can still ring", and if it rings it is told', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, { kind: 'at', date: '2026-12-30', local_time: '07:00' });
    await w.advance(MINUTE);
    w.offline.add(beto);
    const { alarm: answer } = await ana.call<{ alarm: Outgoing }>('cancelAlarm', { params: { alarm } });
    expect(answer.state).toBe('cancel_pending');
    await w.advance(20 * MINUTE);
    expect(await w.state(ana, alarm)).toBe('cancel_pending');
    expect(beto.sounding).toEqual([alarm]);
    w.offline.delete(beto);
    beto.stop();
    await w.advance(SECOND);
    // The message was waiting: it stops being "pending" with what really happened.
    expect(['stopped', 'cancelled']).toContain(await w.state(ana, alarm));
  });

  test('with a network it is confirmed, also while it rings', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    await w.advance(SECOND);
    expect(beto.sounding).toEqual([alarm]);
    await ana.call('cancelAlarm', { params: { alarm } });
    await w.advance(SECOND);
    expect(beto.sounding).toEqual([]);
    expect(await w.state(ana, alarm)).toBe('cancelled');
  });
});

test('editing: until the phone confirms it is "sending", and two editions at once give a conflict with the current version', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const { alarm, rev } = await one(w, ana, beto, TOMORROW);
  await w.advance(SECOND);
  expect(await w.state(ana, alarm)).toBe('stored');
  const body = { base_rev: rev, date: '2026-12-31', local_time: '08:00' };
  const params = { alarm };
  expect((await ana.call<{ alarm: Outgoing }>('updateAlarm', { params, body })).alarm).toMatchObject({ state: 'sent', rev: 2, local_time: '08:00' });
  const response = await ana.raw('updateAlarm', { params, body: { ...body, local_time: '09:00' } });
  expect([response.status, await response.json()]).toMatchObject([409, { error: 'conflict', alarm: { rev: 2, local_time: '08:00' } }]);
  // Outside the schedule there would be nobody to accept it: it needs a new alarm.
  await expect(ana.call('updateAlarm', { params, body: { ...body, base_rev: 2, local_time: '03:00' } })).rejects.toThrow('outside_schedule');
  await w.advance(lima('2026-12-31T07:30:00') - w.time);
  expect(beto.truth.filter((f) => f.type === 'ringing')).toEqual([]);
  await w.advance(30 * MINUTE + SECOND);
  expect(beto.sounding).toEqual([alarm]);
});

test('the alarm follows the clock of whoever receives if they travel', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const { alarm } = await one(w, ana, beto, TOMORROW);
  await w.advance(MINUTE);
  await beto.travel('Europe/Madrid');
  await beto.synchronize();
  expect((await beto.sync()).incoming[0]!.at).toBe(Date.parse('2026-12-31T06:00:00Z'));
  expect([...beto.alarms.values()][0]!.at).toBe(Date.parse('2026-12-31T06:00:00Z'));
  // Ana is not told that Beto travelled.
  expect((await w.see(ana, alarm))!.at).toBe(lima('2026-12-31T07:00:00'));
});

test('S41: the logs have neither names, texts, codes, tokens nor identifiers', async () => {
  const lines: string[] = [];
  const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((k) => vi.spyOn(console, k).mockImplementation((...args) => void lines.push(args.map(String).join(' '))));
  let broken = false;
  const w = start({ breakCall: () => broken });
  const [ana, beto] = [await w.person('MARK-NAME'), await w.person('MARK-OTHER')];
  await w.link(ana, beto);
  const { code } = await ana.call<{ code: { secret: string } }>('createInvite');
  broken = true;
  await w.create(ana, beto, undefined, { text: 'MARK-TEXT' });
  w.push = { send: () => { throw new Error(`MARK-PUSH ${beto.push_id}`); } };
  await w.advance(MINUTE);
  broken = false;
  // A failure of the database, whose message would carry pieces of what was sent.
  w.server.inspect(ana.person)!.db.query('DROP TABLE outgoing');
  expect((await ana.raw('sync')).status).toBe(500);
  await ana.raw('createAlarm', { body: { kind: 'now', text: 'MARK-TEXT' } });
  await ana.raw('seeInvite', { body: { secret: 'f_MARKMARKMARKMARKMARKMA' } });
  await w.server.settled();
  const all = lines.join('\n');
  for (const spy of spies) spy.mockRestore();
  expect(lines.length).toBeGreaterThan(0);
  expect(all).not.toMatch(/MARK/);
  for (const secret of [ana.token!, ana.token!.split('.')[2]!, ana.person, beto.person, beto.push_id, code.secret]) expect(all).not.toContain(secret);
  expect([...new Set(lines)].every((l) => /^Failure in (request|timer|delivery|push): \w+$/.test(l))).toBe(true);
});

test('S43: deleting the account leaves nothing on the server and cuts the links', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const carla = await w.person('Carla');
  await w.link(ana, carla);
  await carla.call('blockPerson', { params: { person: ana.person } });
  const web = await w.browserOf(ana);
  const future = await one(w, ana, beto, TOMORROW, { text: 'x' });
  await w.advance(MINUTE);
  await expect(ana.call('deleteMe')).rejects.toThrow('approval_required');
  await ana.call('deleteMe', { approve: true });
  await w.advance(MINUTE);
  await expect(ana.sync()).rejects.toThrow('unauthorized');
  await expect(web.sync()).rejects.toThrow('unauthorized');
  expect([...w.server.inspect(ana.person)!.db.query(`SELECT name FROM sqlite_master WHERE type = 'table'`)]).toEqual([]);
  for (const friend of [beto, carla]) {
    const { db } = w.server.inspect(friend.person)!;
    for (const table of TABLES) expect(JSON.stringify([...db.query(`SELECT * FROM ${table}`)]), table).not.toContain(ana.person);
  }
  expect((await beto.sync()).links).toEqual([]);
  await w.advance(DAY);
  expect(beto.truth.some((f) => f.alarm === future.alarm && f.type === 'ringing')).toBe(false);
});

test('S43: whoever set an alarm learns that the account of the other one is gone', async () => {
  const w = start();
  const [ana, beto] = await couple(w);
  const { alarm } = await one(w, ana, beto, TOMORROW);
  await w.advance(MINUTE);
  await beto.call('deleteMe', { approve: true });
  await w.advance(MINUTE);
  expect(await w.state(ana, alarm)).toBe('unavailable');
  expect((await w.create(ana, beto)).results[0]).toMatchObject({ state: 'unavailable', reason: null });
});
