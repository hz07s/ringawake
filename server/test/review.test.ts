/** Failures found by an independent review. Each test failed before its correction. */
import { createHash } from 'node:crypto';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { Link, Outgoing } from '@wake/contract';
import { LIMITS } from '@wake/contract';
import { afterEach, describe, expect, test, vi } from 'vitest';
import type { Client } from '../../tools/src/client.ts';
import { fakeServiceAccount } from '../../tools/src/fake-fcm.ts';
import type { Phone } from '../../tools/src/phone.ts';
import type { PeerMessage, Ports } from '../src/core.ts';
import { FcmV1Sender, readServiceAccount } from '../src/push.ts';
import { computeState } from '../src/state.ts';
import { DAY, HOUR, MINUTE, SECOND, World } from './support.ts';

const worlds: World[] = [];
const start = (o?: ConstructorParameters<typeof World>[0]): World => {
  const world = new World(o);
  worlds.push(world);
  return world;
};
afterEach(async () => {
  vi.restoreAllMocks();
  for (const world of worlds.splice(0)) await world.close();
});

const lima = (text: string): number => Date.parse(`${text}-05:00`);
const TOMORROW = { kind: 'at', date: '2026-12-31', local_time: '07:00' } as const;
const quiet = () => vi.spyOn(console, 'error').mockImplementation(() => {});
async function couple(w: World, grant = {}): Promise<[Phone, Phone]> {
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto, grant);
  await w.advance(0);
  return [ana, beto];
}
const one = async (w: World, from: Client, to: Client, when?: Parameters<World['create']>[2], more = {}): Promise<Outgoing> => (await w.create(from, to, when, more)).results[0]!.alarm!;
type Opened = { session: Parameters<Client['enter']>[0] };

/** The same account on another phone, approved by `approver`. What it returns opens the session. */
async function approvedLogin(w: World, approver: Client, approve = true): Promise<() => Promise<Phone>> {
  const fresh = w.phone();
  const { code, claim } = await fresh.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'android', label: 'New' } });
  await approver.call('approveLogin', { body: { code }, approve });
  return async () => {
    fresh.enter((await fresh.call<Opened>('claimLogin', {
      body: { kind: 'android', label: 'New', zone: 'America/Lima', approval_key: fresh.key.publicKey, push: { kind: 'fid', id: fresh.push_id }, code, claim },
    })).session);
    return fresh;
  };
}
const newPhone = async (w: World, approver: Client, approve = true): Promise<Phone> => (await approvedLogin(w, approver, approve))();

/** The outside world of the object of one person, to delay or lose one of its calls. */
const portsOf = (w: World, person: Client): Ports =>
  (w.server as unknown as { people: Map<string, { person: { core: { ports: Ports } } }> }).people.get(person.person)!.person.core.ports;
const alarmId = (from: Client, request: string, to: Client): string => createHash('sha256').update(`${from.person}\n${request}\n${to.person}`).digest('hex').slice(0, 32);

describe('S3: a stolen web session cannot take over the account', () => {
  test('closing the phone from the web does not let the web approve another phone, nor delete the account', async () => {
    const w = start();
    const [, beto] = await couple(w);
    const web = await w.browserOf(beto);
    await web.call('closeDevice', { params: { device: beto.device } });
    await expect(newPhone(w, web, false)).rejects.toThrow('phone_only');
    await expect(web.call('deleteMe')).rejects.toThrow('phone_only');
    // Whoever really lost the phone gets back in after the same wait as a new key.
    w.time += 12 * HOUR - 1;
    await web.sync();
    await expect(newPhone(w, web, false)).rejects.toThrow('phone_only');
    w.time += 12 * HOUR - 1;
    await web.sync();
    w.time += 2;
    await newPhone(w, web, false);
  });

  test('from the web, an alarm for me cannot be moved to the night without accepting it on the phone', async () => {
    const w = start();
    const [ana] = await couple(w);
    const web = await w.browserOf(ana);
    const day = await one(w, web, ana, TOMORROW);
    const night = await one(w, web, ana, { ...TOMORROW, local_time: '03:00' });
    expect(night.state).toBe('awaiting_approval');
    await web.call('updateAlarm', { params: { alarm: night.alarm }, body: { base_rev: night.rev, date: TOMORROW.date, local_time: '03:01' } }).catch(() => null);
    await expect(web.call('updateAlarm', { params: { alarm: day.alarm }, body: { base_rev: day.rev, date: TOMORROW.date, local_time: '04:00' } })).rejects.toThrow('outside_schedule');
    await w.advance(lima('2026-12-31T04:30:00') - w.time);
    expect(ana.truth.filter((f) => f.type === 'ringing')).toEqual([]);
  });

  test('unblocking needs the fingerprint of the phone that rings, not that of an old one', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    await beto.call('blockPerson', { params: { person: ana.person } });
    const fresh = await newPhone(w, beto);
    await expect(beto.call('unblockPerson', { params: { person: ana.person }, approve: true })).rejects.toThrow('phone_only');
    await fresh.call('unblockPerson', { params: { person: ana.person }, approve: true });
  });
});

describe('what is said about an alarm is true', () => {
  test('S39: a new phone that never had it cannot confirm the cancellation for the old one, which can still ring', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, { ...TOMORROW, date: '2026-12-30', local_time: '08:00' });
    await w.advance(MINUTE);
    const enter = await approvedLogin(w, beto);
    w.offline.add(beto);
    await ana.call('cancelAlarm', { params: { alarm } });
    const fresh = await enter();
    await fresh.synchronize();
    w.phones.push(fresh);
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm)).toBe('cancel_pending');
    // The one that has it is still the one that confirms.
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm)).toBe('cancelled');
    expect(beto.alarms.get(alarm)!.phase).toBe('over');
  });

  test('cancelling while the creation is still on its way: it never says "it will not ring" and then rings', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    quiet();
    for (const lost of [false, true]) {
      const ports = portsOf(w, ana);
      const real = ports.call;
      let release = () => {};
      const waiting = new Promise<void>((resolve) => { release = resolve; });
      ports.call = (async (person: string, message: PeerMessage) => {
        if (message.type === 'create_alarm') {
          await waiting;
          if (lost) throw new Error('unreachable');
        }
        return real(person, message);
      }) as Ports['call'];
      const request = `slow-request-${lost}-0001`;
      const creating = ana.call('createAlarm', { body: { kind: 'now', request_id: request, to: [beto.person] } });
      const id = alarmId(ana, request, beto);
      await vi.waitFor(async () => expect(await w.state(ana, id)).toBe('sent'));
      const cancelling = ana.call<{ alarm: Outgoing }>('cancelAlarm', { params: { alarm: id } });
      await new Promise((resolve) => setTimeout(resolve, 20));
      release();
      await creating;
      expect((await cancelling).alarm.state).toBe('cancel_pending');
      ports.call = real;
      await w.advance(MINUTE);
      expect(beto.truth.filter((f) => f.alarm === id && f.type === 'ringing'), String(lost)).toEqual([]);
      expect(await w.state(ana, id)).toBe('cancelled');
      await w.advance(10 * MINUTE);
    }
  });

  test('the server dies between giving the alarm and keeping the answer: it does not say "it will not ring" about one that will', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.offline.add(beto);
    const ports = portsOf(w, ana);
    const real = ports.call;
    let given = false;
    ports.call = (async (person: string, message: PeerMessage) => {
      await real(person, message);
      given = true;
      return new Promise(() => {});
    }) as Ports['call'];
    const request = 'dies-in-the-middle-01';
    const cut = ana.raw('createAlarm', { body: { ...TOMORROW, request_id: request, to: [beto.person] } }).then(() => 'answered', () => 'cut');
    await vi.waitFor(() => expect(given).toBe(true));
    w.server.forgetMemory();
    expect(await cut).toBe('cut');
    await w.advance(11 * MINUTE);
    const id = alarmId(ana, request, beto);
    const said = await w.state(ana, id);
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(DAY + HOUR);
    const rang = beto.truth.some((f) => f.alarm === id && f.type === 'ringing');
    expect([said, rang]).not.toEqual(['not_delivered', true]);
  });

  test('a late notification does not arrive after a newer state', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.offline.add(beto);
    const { alarm } = await one(w, ana, beto);
    const real = w.push;
    // Google does not answer for a moment, just when "it has not arrived" has to go out.
    w.push = { send: async (r) => (r.data.type === 'status' ? 'retry' : real.send(r)) };
    await w.advance(MINUTE);
    w.offline.delete(beto);
    beto.needsSync = true;
    await w.advance(SECOND);
    beto.stop();
    w.push = real;
    beto.awake(alarm);
    await w.advance(MINUTE);
    expect(w.pushesTo(ana, 'status').map((m) => (m as { state: string }).state)).toEqual(['awake']);
  });

  test('"Silence until tomorrow" on the phone does not drop an alarm that the server still gives for good', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(MINUTE);
    beto.silenceHere(ana.person, lima('2026-12-31T05:00:00'));
    beto.needsSync = true;
    await w.advance(MINUTE);
    expect(await w.state(ana, alarm)).toBe('stored');
    await w.advance(lima('2026-12-31T07:00:01') - w.time);
    expect(beto.sounding).toEqual([alarm]);
  });

  test('"wake now" is not "ready on the phone" for a day because the phone says that it is for tomorrow', () => {
    const facts = { kind: 'now', rev: 1, at: 0, expires_at: LIMITS.startWindowMs, status: 'active' } as const;
    const events = [{ event_id: 'e'.repeat(16), alarm: 'a'.repeat(32), rev: 1, n: 1, at: 0, type: 'stored', scheduled_for: DAY } as const];
    expect(computeState(facts, events, LIMITS.startWindowMs + MINUTE).state).toBe('unconfirmed');
  });
});

describe('editing', () => {
  test('one that the phone already refused is over: it does not come back to life out of sight', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.refuseAlone(beto);
    await w.advance(MINUTE);
    const seen = (await w.see(ana, alarm))!;
    expect(seen.state).toBe('unavailable');
    await expect(ana.call('updateAlarm', { params: { alarm }, body: { base_rev: seen.rev, date: '2027-01-02', local_time: '07:00' } })).rejects.toThrow('unavailable');
    await w.advance(3 * DAY);
    expect(beto.truth.filter((f) => f.type === 'ringing')).toEqual([]);
  });

  test('over and over: it is limited, and what the phone says afterwards still counts', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(SECOND);
    let edits = 0;
    let refused = '';
    for (let n = 0; n < 70 && !refused; n++) {
      const body = { base_rev: (await w.see(ana, alarm))!.rev, date: TOMORROW.date, local_time: n % 2 ? '07:00' : '07:30' };
      const response = await ana.raw('updateAlarm', { params: { alarm }, body });
      if (response.ok) edits++;
      else refused = ((await response.json()) as { error: string }).error;
      await w.advance(SECOND);
    }
    expect([refused, edits < 30]).toEqual(['limit_reached', true]);
    expect(await w.state(ana, alarm)).toBe('stored');
    await ana.call('cancelAlarm', { params: { alarm } });
    await w.advance(SECOND);
    expect(await w.state(ana, alarm)).toBe('cancelled');
  });

  test('a phone that repeats "stored" many times does not fill the record of the alarm', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto);
    const events = Array.from({ length: 80 }, (_, n) => ({ event_id: `stored-many-times-${n}`, alarm, rev: 1, n: n + 1, at: w.time, type: 'stored', scheduled_for: w.time }));
    await beto.call('pushEvents', { body: { events } });
    await beto.call('pushEvents', { body: { events: [{ event_id: 'it-rings-at-the-end', alarm, rev: 1, n: 81, at: w.time, type: 'ringing', until: w.time + MINUTE }] } });
    expect(await w.state(ana, alarm)).toBe('ringing');
  });
});

describe('deliveries', () => {
  test('S35: a phone with a new address gets what was waiting', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    w.fcm.gone.add(beto.push_id);
    await one(w, ana, beto);
    await w.advance(15 * SECOND);
    const id = 'new-address-of-beto';
    await beto.call('updateDevice', { body: { push: { kind: 'fid', id } } });
    (beto as { push_id: string }).push_id = id;
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
  });

  test('after a long failure between objects, "wake now" does not wait hours behind an old message', async () => {
    let broken = false;
    const w = start({ breakCall: (_person, type) => broken && type !== 'alarm_status' });
    const [ana, beto] = await couple(w, {});
    quiet();
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(SECOND);
    broken = true;
    await ana.call('cancelAlarm', { params: { alarm } });
    await w.advance(3 * HOUR);
    broken = false;
    await one(w, ana, beto);
    await w.advance(SECOND);
    expect(beto.sounding).toHaveLength(1);
  });

  test('a phone without a network at the time when the account of a friend is deleted gets a valid answer', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const { alarm } = await one(w, ana, beto, TOMORROW);
    await w.advance(MINUTE);
    w.offline.add(beto);
    await ana.call('deleteMe', { approve: true });
    await w.advance(MINUTE);
    w.offline.delete(beto);
    await beto.synchronize();
    expect(beto.alarms.get(alarm)!.phase).toBe('over');
  });
});

test('FCM: if whoever asked for the access token dies, the others do not wait forever', async () => {
  vi.useFakeTimers();
  try {
    let asked = 0;
    const answer = (url: string) => (url.endsWith('/token') ? (asked++ === 0 ? new Promise<Response>(() => {}) : Promise.resolve(Response.json({ access_token: 'x', expires_in: 3600 }))) : Promise.resolve(Response.json({})));
    const push = new FcmV1Sender(readServiceAccount(fakeServiceAccount('http://google')), { now: Date.now, fetch: ((url: string) => answer(url)) as typeof fetch });
    const request = { target: { kind: 'fid', id: 'phone-1' }, data: { type: 'sync', v: '1', seq: '1', server_time: '1' }, ttlMs: 1000, urgent: true } as const;
    void push.send(request);
    await vi.waitFor(() => expect(asked).toBe(1));
    const second = push.send(request);
    await vi.advanceTimersByTimeAsync(10_000);
    expect(await second).toBe('retry');
    expect(await push.send(request)).toBe('accepted');
  } finally {
    vi.useRealTimers();
  }
});

describe('sessions', () => {
  test('the web can ask every 2 seconds whether it was approved, as the contract says', async () => {
    const w = start({ brake: undefined as never });
    const web = w.webClient();
    w.time = Math.ceil(w.time / MINUTE) * MINUTE;
    const { code, claim } = await web.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'web', label: 'Chrome' } });
    for (let n = 0; n < LIMITS.loginMs / (2 * SECOND) - 1; n++) {
      expect((await web.raw('claimLogin', { body: { kind: 'web', label: 'Chrome', zone: 'America/Lima', code, claim } })).status, String(n)).toBe(200);
      w.time += 2 * SECOND;
    }
  });

  test('S36: when a web session expires its live channel is cut and it leaves the list', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const web = await w.browserOf(ana);
    const closed: number[] = [];
    const heard: string[] = [];
    const { sockets } = (w.server as unknown as { people: Map<string, { sockets: Map<unknown, string> }> }).people.get(ana.person)!;
    sockets.set({ send: (text: string) => heard.push(text), close: (code: number) => closed.push(code) }, web.device);
    w.time += 12 * HOUR;
    await one(w, beto, beto, TOMORROW);
    await one(w, ana, beto);
    await w.advance(SECOND);
    expect(closed).toContain(4001);
    expect(heard).toEqual([]);
    expect((await ana.call<{ devices: unknown[] }>('listDevices')).devices).toHaveLength(1);
  });

  test('a new account that only has the web keeps its cookie as long as its session', async () => {
    const w = start();
    const response = await w.webClient().raw('createPerson', { body: { kind: 'web', name: 'Ana', label: 'Firefox', zone: 'America/Lima' } });
    expect(response.headers.get('set-cookie')).toContain(`Max-Age=${(90 * DAY) / 1000}`);
  });

  test('with files, a deleted account answers "unauthorized" and not "internal"', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'wake-'));
    const w = start({ dataDir: dir });
    const ana = await w.person('Ana');
    await ana.call('deleteMe', { approve: true });
    await w.server.settled();
    const { status } = await ana.raw('sync');
    await worlds.pop()!.close();
    rmSync(dir, { recursive: true, force: true });
    expect(status).toBe(401);
  });
});

describe('links', () => {
  test('S11: whoever withdraws before the confirmation leaves nothing to confirm on the other side', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
    await beto.call<{ link: Link }>('acceptInvite', { body: { secret: link.secret, grant: null } });
    expect((await ana.sync()).links).toHaveLength(1);
    await beto.call('removeLink', { params: { person: ana.person } });
    await w.advance(SECOND);
    expect((await ana.sync()).links).toEqual([]);
  });

  test('S19: touching a setting that the other cannot see does not make their screen move', async () => {
    const w = start();
    const [ana, beto] = await couple(w);
    const live = w.live(ana);
    const { settings } = (await beto.sync()).links[0]!.i_allow!;
    const { seq } = await ana.sync();
    await beto.call('putGrant', { params: { person: ana.person }, body: { ...settings, speak_text: true }, approve: true });
    await w.advance(SECOND);
    expect([live, (await ana.sync()).seq]).toEqual([[], seq]);
  });
});
