/**
 * Many random stories: messages lost, repeated, delayed and in disorder, phones without a network and with a wrong clock,
 * restarts of the phone and of the server, also in the middle of a call, calls between objects that fail before or after being
 * done, cancellations that overtake the creation, changes of phone, and alarms that repeat.
 * What whoever sets the alarm sees is compared with what really happened on the phone.
 *
 * With the rest of the tests there are 60. `SEQUENCES=3000 npm run test:long` for the long one; `SEED=n` starts at another.
 */
import { LIMITS, REPEAT_TRANSITIONS } from '@wake/contract';
import type { AlarmState } from '@wake/contract';
import { expect, test, vi } from 'vitest';
import { Phone, RING } from '../../tools/src/phone.ts';
import type { Slow } from '../src/node-server.ts';
import { DAY, HOUR, MINUTE, SECOND, World, seeded } from './support.ts';

const SEQUENCES = Number(process.env.SEQUENCES ?? 60);
const FIRST = Number(process.env.SEED ?? 1);

/** Which fact proves each state. The rest are `inferred`: they claim nothing about the phone. */
const PROOF: Partial<Record<AlarmState, string>> = {
  stored: 'stored', ringing: 'ringing', paused_between_rounds: 'round_ended', stopped: 'stopped', awake: 'awake', no_answer: 'no_answer', not_rung: 'not_rung', cancelled: 'cancelled',
};
const LAST: Record<string, AlarmState> = { stopped: 'stopped', awake: 'awake', no_answer: 'no_answer', not_rung: 'not_rung' };

/** One account: its first phone and those that came later. Only the last one is told new things. */
interface Sleeper { person: string; phones: Phone[] }
const current = (s: Sleeper): Phone => s.phones.at(-1)!;
const quietly = async (work: Promise<unknown>): Promise<void> => { await work.catch((e: unknown) => { if (!(e instanceof Error && /^(4\d\d|503) |no network/.test(e.message))) throw e; }); };
/** Lets everything that does not wait for anybody finish. */
const breathe = async (): Promise<void> => { for (let n = 0; n < 5; n++) await new Promise((resolve) => setImmediate(resolve)); };

async function story(seed: number, seen: Map<string, number>): Promise<{ deaths: number; changes: number }> {
  const random = seeded(seed);
  const chance = (p: number) => random() < p;
  const pick = <T>(list: readonly T[]): T => list[Math.floor(random() * list.length)]!;
  let failing = 0;
  let deaths = 0;
  /** What happens to the next call between objects. */
  let next: (() => Slow) | null = null;
  const w = new World({
    random, trouble: { lose: random() * 0.6, repeat: random() * 0.5, delayMs: [0, pick([0, 5 * SECOND, MINUTE, 15 * MINUTE])], degrade: 0.2 },
    breakCall: () => {
      const slow = next;
      next = null;
      return slow?.() ?? (chance(failing) ? (chance(0.5) ? true : 'after') : false);
    },
  });
  try {
    const ana = await w.person('Ana');
    const sleepers: Sleeper[] = [];
    for (let n = 0; n < 2; n++) {
      const phone = w.phone(pick(['America/Lima', 'Europe/Madrid']), pick([0, -40 * MINUTE, 3 * HOUR]));
      await phone.register(`Sleeper ${n}`);
      w.phones.push(phone);
      sleepers.push({ person: phone.person, phones: [phone] });
      await w.link(ana, phone, { start_min: 0, end_min: 1440, now_per_day: 10, alarms_per_day: 10 });
    }
    const live = w.live(ana);
    const alarms = new Map<string, { owner: Sleeper; expires: number; repeats: boolean }>();
    /** When it was said that it will not ring any more. */
    const lost = new Map<string, number>();
    let read = 0;

    const factsOf = (owner: Sleeper, id: string) => owner.phones.flatMap((p) => p.truth).filter((f) => f.alarm === id);
    let requests = 0;

    /** At any moment, nothing may be claimed without its fact. */
    const check = async (): Promise<void> => {
      const states: [string, AlarmState][] = live.slice(read).flatMap((m) => (m.type === 'outgoing' ? [[m.alarm.alarm, m.alarm.state] as [string, AlarmState]] : []));
      read = live.length;
      for (const o of (await ana.sync()).outgoing) {
        states.push([o.alarm, o.state]);
        // Also those whose answer never came back.
        if (!alarms.has(o.alarm)) alarms.set(o.alarm, { owner: sleepers.find((s) => s.person === o.to)!, expires: o.at + LIMITS.startWindowMs, repeats: o.repeat !== null });
      }
      for (const [id, state] of states) {
        const known = alarms.get(id);
        if (!known) continue;
        const facts = factsOf(known.owner, id);
        if (known.repeats) expect(Object.keys(REPEAT_TRANSITIONS), `seed ${seed}: one that repeats`).toContain(state);
        seen.set(state, (seen.get(state) ?? 0) + 1);
        const proof = PROOF[state];
        if (proof) expect(facts.map((f) => f.type), `seed ${seed}: ${state} of ${id}`).toContain(proof);
        if (state === 'not_delivered' && !lost.has(id)) lost.set(id, w.time);
      }
    };

    failing = random() * 0.4;
    for (let step = 0; step < 14; step++) {
      const owner = pick(sleepers);
      const phone = current(owner);
      const awake = owner.phones.filter((p) => !w.off.has(p));
      const reachable = !w.off.has(phone) && !w.offline.has(phone);
      const mine = [...alarms].filter(([, a]) => a.owner === owner).map(([id]) => id);
      const hour = () => ({ kind: 'at' as const, date: new Date(w.time + HOUR).toISOString().slice(0, 10), local_time: `${String(Math.floor(random() * 24)).padStart(2, '0')}:${String(Math.floor(random() * 60)).padStart(2, '0')}` });
      const cancel = (id: string) => quietly(ana.call('cancelAlarm', { params: { alarm: id } }));
      switch (pick(['now', 'now', 'at', 'at', 'cancel', 'edit', 'stop', 'stop', 'awake', 'offline', 'online', 'turn off', 'restart', 'server', 'revoke', 'pause', 'wait', 'repeat', 'accept', 'skip', 'travel', 'change phone', 'in flight', 'in flight'])) {
        case 'now':
        case 'at': {
          await w.create(ana, phone, chance(0.5) ? {} : hour(), { text: chance(0.5) ? 'wake up' : null });
          break;
        }
        case 'cancel':
          if (mine.length > 0) await cancel(pick(mine));
          break;
        case 'edit': {
          const current = (await ana.sync()).outgoing.filter((o) => o.kind === 'at' && mine.includes(o.alarm));
          if (current.length === 0) break;
          const o = pick(current);
          const body = { base_rev: chance(0.8) ? o.rev : 1, date: o.date, local_time: pick(['07:00', '12:30', '23:59']) };
          await quietly(ana.call('updateAlarm', { params: { alarm: o.alarm }, body }));
          break;
        }
        case 'repeat': await quietly(w.create(ana, phone, { ...hour(), repeat: { weekdays: [1, 2, 3, 4, 5, 6, 7].filter((day) => day < 3 || chance(0.7)) } })); break;
        case 'accept': if (reachable) for (const [id, a] of phone.alarms) if (a.phase === 'asking') await quietly(phone.call('acceptAlarm', { params: { alarm: id }, approve: true })); break;
        case 'skip': for (const [id, a] of phone.alarms) if (a.weekdays && !w.off.has(phone)) phone.skipHere(id); break;
        case 'travel': if (reachable) await quietly(phone.travel(pick(['America/Lima', 'Europe/Madrid']))); break;
        case 'change phone':
          if (reachable && chance(0.5)) await quietly(w.changePhone(phone, phone.zone, pick([0, -40 * MINUTE, 3 * HOUR])).then((fresh) => owner.phones.push(fresh)));
          break;
        case 'in flight': {
          await w.server.settled();
          const [reached, end] = [Promise.withResolvers<void>(), Promise.withResolvers<boolean>()];
          const before = chance(0.5);
          next = () => { reached.resolve(); return before ? { before: end.promise } : { after: end.promise }; };
          const request = { text: 'x', request_id: `in-flight-in-flight-${requests++}` };
          const when = chance(0.5) ? {} : hour();
          const what = pick(['create', 'create', 'cancel', 'upload']);
          const work = what === 'create' ? w.create(ana, phone, when, request) : what === 'cancel' && mine.length > 0 ? cancel(pick(mine)) : reachable ? phone.synchronize() : Promise.resolve();
          // It is looked at below. Without this, a refusal while something else is awaited would end the test.
          work.catch(() => {});
          await Promise.race([reached.promise, work.then(breathe, () => {})]);
          // Whoever set it sees it in the list before the server of the other person has answered, and cancels it.
          const others: Promise<unknown>[] = [];
          if (what === 'create' && chance(0.7)) for (const o of (await ana.sync()).outgoing) if (!alarms.has(o.alarm)) others.push(cancel(o.alarm));
          await breathe();
          next = null;
          if (chance(0.5)) {
            deaths++;
            w.server.forgetMemory();
            w.live(ana).push = (...m) => live.push(...m);
            // What was already on its way can still arrive, also after the cancellation that is sent now.
            if (what === 'create' && chance(0.7)) for (const o of (await ana.sync()).outgoing) if (!alarms.has(o.alarm)) others.push(cancel(o.alarm));
            if (chance(0.7)) { await Promise.all(others); end.resolve(false); }
          } else end.resolve(chance(0.4));
          await Promise.all([quietly(work), ...others]);
          // The page tries again with the same identifier.
          if (what === 'create' && chance(0.5)) await quietly(w.create(ana, phone, when, request));
          break;
        }
        case 'stop': if (awake.length > 0) pick(awake).stop(); break;
        case 'awake': if (mine.length > 0 && awake.length > 0) pick(awake).awake(pick(mine)); break;
        case 'offline': w.offline.add(phone); break;
        case 'online': w.offline.delete(phone); phone.needsSync = true; break;
        case 'turn off': w.off.add(phone); break;
        case 'restart':
          // Only what is on disk survives.
          Object.assign(phone, structuredClone({ alarms: phone.alarms, queue: phone.queue, orders: phone.orders, grants: phone.grants, seq: phone.seq }));
          w.off.delete(phone);
          phone.restart();
          break;
        case 'server': await w.server.settled(); w.server.forgetMemory(); w.live(ana).push = (...m) => live.push(...m); break;
        case 'revoke': if (chance(0.3) && !w.off.has(phone)) phone.revokeHere(ana.person); break;
        case 'pause': if (chance(0.5) && !w.off.has(phone)) phone.silenceHere(ana.person, w.time + HOUR); break;
        default: break;
      }
      await check();
      await w.advance(pick([0, 3 * SECOND, 30 * SECOND, MINUTE, 3 * MINUTE, 11 * MINUTE, 40 * MINUTE, 3 * HOUR]));
      await check();
    }

    // Everything works again: what is seen must become what happened.
    failing = 0;
    w.fcm.trouble = { lose: 0, repeat: 0, delayMs: [0, 0], degrade: 0 };
    w.offline.clear();
    for (const phone of w.off) (phone as Phone).restart();
    w.off.clear();
    for (const phone of w.phones) phone.needsSync = true;
    await w.advance(35 * MINUTE);
    await check();
    /** Repeating ones that the phone removed and that are told later, so as not to give away the moment (D57). */
    const untold: { id: string; at: number }[] = [];
    for (const o of (await ana.sync()).outgoing) {
      const known = alarms.get(o.alarm);
      if (!known) continue;
      const name = `seed ${seed}: ${o.kind} ${o.alarm} ${o.state}`;
      const facts = factsOf(known.owner, o.alarm);
      const phone = current(known.owner);
      // What the previous phone kept does not count: the one that will ring is this one (S35).
      const removedHere = o.repeat !== null && phone.alarms.get(o.alarm)?.phase === 'over' && facts.some((f) => f.type === 'silent');
      if (o.state === 'stored' && removedHere) untold.push({ id: o.alarm, at: o.at });
      // How each day goes is private: while one that repeats rings, it still shows as kept (D50).
      else if (o.state === 'stored' && o.repeat) expect(['stored', 'ringing', 'gap', 'check_wait', 'checking'], name).toContain(phone.alarms.get(o.alarm)?.phase);
      else if (o.state === 'stored') expect(phone.alarms.get(o.alarm)?.phase, name).toBe('stored');
      if (w.time > known.expires + 30 * MINUTE && o.kind === 'now') expect(['sent', 'late', 'cancel_pending', 'awaiting_approval', 'ringing', 'paused_between_rounds'], name).not.toContain(o.state);
      const last = facts.at(-1)?.type ?? '';
      if (last in LAST && o.state !== 'unavailable' && o.kind === 'now' && known.owner.phones.length === 1) expect(o.state, name).toBe(LAST[last]);
    }

    for (const [owner, phone] of sleepers.flatMap((s) => s.phones.map((p) => [s, p] as const))) {
      expect(phone.queue, `seed ${seed}`).toEqual([]);
      for (const [id, { owner: whose, expires, repeats }] of alarms) {
        if (whose !== owner) continue;
        const facts = phone.truth.filter((f) => f.alarm === id);
        const rings = facts.filter((f) => f.type === 'ringing');
        if (repeats) {
          const gone = facts.findIndex((f) => ['cancelled', 'silent', 'refused'].includes(f.type));
          if (gone >= 0) expect(facts.slice(gone + 1).some((f) => f.type === 'ringing'), `seed ${seed}: rang after being removed`).toBe(false);
          continue;
        }
        expect(rings.length, `seed ${seed}: too many rounds`).toBeLessThanOrEqual(RING.rounds * (RING.checks + 1));
        // Once it says that it is over, it is over.
        const over = facts.findIndex((f) => ['cancelled', 'awake', 'no_answer', 'not_rung', 'silent'].includes(f.type));
        if (over >= 0) expect(facts.slice(over + 1).some((f) => f.type === 'ringing'), `seed ${seed}: rang after ending`).toBe(false);
        // "Wake now" never starts late.
        const now = (await ana.sync()).outgoing.find((o) => o.alarm === id)?.kind === 'now';
        if (now && rings[0]) expect(rings[0].time, `seed ${seed}: started late`).toBeLessThan(expires + SECOND);
        if (lost.has(id) && rings[0]) expect(rings[0].time, `seed ${seed}: started after saying that it would not`).toBeLessThanOrEqual(lost.get(id)!);
      }
    }
    // At the latest 2 hours before its time, it no longer shows as kept.
    for (const { id, at } of untold.sort((x, y) => x.at - y.at)) {
      await w.advance(Math.max(0, at - 2 * HOUR + MINUTE - w.time));
      expect(await w.state(ana, id), `seed ${seed}: ${id} told`).not.toBe('stored');
    }
    // And a day and something later nothing is left.
    if (seed % 10 === 0) {
      await w.advance(3 * DAY);
      expect((await ana.sync()).outgoing.filter((o) => !o.repeat && o.at < w.time - 2 * DAY), `seed ${seed}`).toEqual([]);
    }
    return { deaths, changes: sleepers.reduce((n, s) => n + s.phones.length - 1, 0) };
  } finally {
    await w.close();
  }
}

test(`no state claims anything without its event, in ${SEQUENCES} random stories`, async () => {
  const quiet = vi.spyOn(console, 'error').mockImplementation(() => {});
  const seen = new Map<string, number>();
  const total = { deaths: 0, changes: 0 };
  for (let seed = FIRST; seed < FIRST + SEQUENCES; seed++) {
    try {
      const { deaths, changes } = await story(seed, seen);
      total.deaths += deaths;
      total.changes += changes;
    } catch (error) {
      throw new Error(`SEED=${seed} SEQUENCES=1: ${error instanceof Error ? error.message : String(error)}`, { cause: error });
    }
  }
  quiet.mockRestore();
  if (process.env.SEQUENCES) console.log(Object.fromEntries([...seen].sort()), total);
  // If a state never appears, the simulation is not testing it.
  expect(Math.min(total.deaths, total.changes)).toBeGreaterThan(SEQUENCES >= 60 ? 0 : -1);
  if (SEQUENCES >= 1000) for (const state of ['sent', 'late', 'stored', 'ringing', 'paused_between_rounds', 'stopped', 'awake', 'no_answer', 'not_delivered', 'unconfirmed', 'not_rung', 'cancel_pending', 'cancelled', 'unavailable']) expect(seen.get(state) ?? 0, state).toBeGreaterThan(0);
}, 3_600_000);
