/**
 * A phone without Android: it speaks the contract, keeps what a real one must keep and rings by itself. It is the reference
 * for `android/sync` and `android/core`, and what the simulation compares with what whoever sets the alarm sees.
 */
import { randomBytes } from 'node:crypto';
import type { GrantSettings, Incoming, PhoneEvent, Snapshot } from '@wake/contract';
import { LIMITS } from '@wake/contract';
import { FOREVER, mayRing } from '../../server/src/permission.ts';
import { occurrences } from '../../server/src/repeat.ts';
import { instantOf, localDate } from '../../server/src/time.ts';
import { Client, Refusal } from './client.ts';
import type { Fetch } from './client.ts';

const MINUTE = 60_000;
/** D13 and D12. */
export const RING = { rounds: 3, roundMs: 2 * MINUTE, gapMs: MINUTE, checks: 2, checkAfterMs: 5 * MINUTE, checkMs: MINUTE };

interface LocalAlarm {
  id: string; from: string; rev: number; kind: 'now' | 'at'; at: number; expires_at: number; accepted: boolean; has_text: boolean; text: string | null;
  /** Local day and hour, of `at` ones. If it repeats, `date` is the first day and `at` the next time it rings. */
  date: string | null; local_time: string | null;
  /** Only if it repeats (D50): then `expires_at` is the end of the repetition. */
  weekdays: number[] | null;
  skip: string | null;
  /** `seq` of the message or snapshot that brought it. */
  seq: number;
  phase: 'asking' | 'stored' | 'ringing' | 'gap' | 'check_wait' | 'checking' | 'over';
  round: number;
  checks: number;
  /** When the phase ends. */
  until: number;
  /** Counter of events. It survives restarts. */
  n: number;
}
type LocalGrant = { settings: GrantSettings; expires_at: number; paused_until: number; suspended: boolean };
type Detail = { type: PhoneEvent['type'] } & Record<string, unknown>;

/** What really happened, with the clock already corrected, to compare. */
export interface Fact { alarm: string; type: PhoneEvent['type'] | 'silent'; time: number; reason?: string; /** Of one that repeats: it stays on this phone, for its own history (D41, D50). */ private?: true }

/** What the server is told about one that repeats. */
const ABOUT_ALL = ['stored', 'refused', 'cancelled'];
type Arrived = Omit<LocalAlarm, 'phase' | 'round' | 'checks' | 'until' | 'n'>;

export class Phone extends Client {
  readonly push_id = `fake_${randomBytes(12).toString('hex')}`;
  private readonly clock: () => number;
  readonly truth: Fact[] = [];

  // What is on disk.
  alarms = new Map<string, LocalAlarm>();
  queue: PhoneEvent[] = [];
  /** Restrictions made without a connection. They rule here from the first moment (S4). */
  orders: { name: 'revokeGrant' | 'pauseAll' | 'cutAll' | 'pausePerson' | 'blockPerson' | 'declineAlarm' | 'skipAlarm'; params: Record<string, string>; body?: unknown }[] = [];
  grants = new Map<string, LocalGrant>();
  names = new Map<string, string>();
  seq = 0;
  allPausedUntil = 0;
  /** For Settings: the phone does nothing different with it (D57). */
  repeatChanges: 'later' | 'at_once' = 'later';
  zone: string;
  /** Server minus phone. It only comes from HTTPS answers, never from a push: one that was delayed would turn the clock back. */
  offset = 0;

  needsSync = true;
  /**
   * Alarms that this copy of the permissions would refuse, until the server is asked once (D60). Only in memory: nothing is
   * confirmed, so if the process dies the server sends them again.
   */
  private readonly doubts = new Map<string, Arrived>();
  /** The last `applied` that the server took. */
  private confirmed = 0;

  constructor(o: { server: string; fetch?: Fetch; zone?: string; clock?: () => number }) {
    super(o);
    this.zone = o.zone ?? 'America/Lima';
    this.clock = o.clock ?? Date.now;
  }

  get now(): number {
    return this.clock() + this.offset;
  }

  async register(name: string): Promise<void> {
    this.enter(await this.call('createPerson', {
      body: { kind: 'android', name, label: 'Simulated phone', zone: this.zone, approval_key: this.key.publicKey, push: { kind: 'fid', id: this.push_id } },
    }));
    await this.synchronize();
  }

  // ---------- Arrives ----------

  receive(data: Record<string, string>): void {
    const now = Math.max(this.now, Number(data.server_time));
    if (data.type === 'alarm') {
      // Using an idle permission renews it, here too: the snapshot with the new date may not have arrived.
      const grant = this.grants.get(data.sender!);
      if (grant?.settings.lasts === 'idle_90d' && now < grant.expires_at) grant.expires_at = Math.max(grant.expires_at, Number(data.server_time) + LIMITS.grantIdleMs);
      this.keep({
        id: data.alarm!, from: data.sender!, rev: Number(data.rev), kind: data.kind as 'now' | 'at', at: Number(data.at), expires_at: Number(data.expires_at),
        accepted: data.accepted === '1', has_text: data.has_text === '1', text: null, seq: Number(data.seq),
        date: data.date ?? null, local_time: data.local_time ?? null, weekdays: data.weekdays ? data.weekdays.split(',').map(Number) : null, skip: data.skip ?? null,
      }, now, false);
      if (data.has_text === '1') this.needsSync = true;
    } else if (data.type === 'remove') this.remove(data.alarm!, Number(data.rev));
    else this.needsSync = true;
    if (Number(data.seq) > this.seq + 1) this.needsSync = true;
  }

  /** The server gives it once and forgets it (S44): "it has one" without saying which means the one that is already here. */
  private textOf(a: Arrived): string | null {
    return a.text ?? (a.has_text ? (this.alarms.get(a.id)?.text ?? null) : null);
  }

  private refusal(a: Arrived, now: number): string | null {
    // A pause does not refuse one that repeats: only the days inside the pause do not ring.
    if (a.weekdays) {
      const next = this.next(a, now);
      return next === null ? 'expired' : this.verdict(a, next) === 'no_permission' ? 'no_permission' : null;
    }
    return now >= a.expires_at ? 'expired' : this.verdict(a, Math.max(now, a.at));
  }

  /** `sure`: the permissions here are those of the server, or it cannot be asked. */
  private keep(a: Arrived, now: number, sure: boolean): void {
    const old = this.alarms.get(a.id);
    if (old && a.rev <= old.rev && old.phase !== 'asking') {
      if (a.rev === old.rev && a.text) old.text = a.text;
      return;
    }
    const refusal = this.refusal(a, now);
    if (refusal && refusal !== 'expired' && !sure) {
      this.doubts.set(a.id, a);
      this.needsSync = true;
      return;
    }
    const alarm: LocalAlarm = { ...a, text: this.textOf(a), phase: 'stored', round: 0, checks: 0, until: 0, n: old?.n ?? 0 };
    this.alarms.set(a.id, alarm);
    if (refusal) return this.finish(alarm, { type: 'refused', reason: refusal });
    if (alarm.weekdays) alarm.at = this.next(alarm, now)!;
    this.say(alarm, { type: 'stored', scheduled_for: Math.max(alarm.at, now) });
  }

  /** Asked, or it was not possible. An answer from before the message knows nothing about it: then it is asked again. */
  private decide(answered: number | null): void {
    for (const [id, a] of [...this.doubts]) {
      if (answered !== null && answered < a.seq) {
        this.needsSync = true;
        continue;
      }
      this.doubts.delete(id);
      // With an answer, `apply` has already decided about every alarm that still exists.
      if (answered === null) this.keep(a, this.now, true);
    }
  }

  /** The next time of one that repeats, after `after`. Null = it is over. */
  private next(alarm: Arrived, after: number): number | null {
    const { date, local_time, weekdays, skip } = alarm;
    return occurrences({ date: date!, local_time: local_time!, weekdays: weekdays!, until: alarm.expires_at, skip }, this.zone, after)[0]?.at ?? null;
  }

  /** The same check as the server, with what this phone knows (S2). Null = it may ring. */
  private verdict(alarm: Arrived, at: number): string | null {
    if (alarm.from === this.person) return null;
    const grant = this.grants.get(alarm.from);
    const result = mayRing(grant ? { ...grant.settings, ...grant, all_paused_until: this.allPausedUntil } : null, { kind: alarm.kind, at, accepted: alarm.accepted }, this.zone);
    return result === 'ring' ? null : result === 'ask' ? 'no_permission' : result;
  }

  private remove(id: string, rev: number): void {
    this.doubts.delete(id);
    const alarm = this.alarms.get(id);
    if (!alarm) {
      // It never arrived. The mark prevents a delayed creation from bringing it back.
      const mark: LocalAlarm = { id, from: '', rev, kind: 'at', at: 0, expires_at: 0, accepted: false, has_text: false, text: null, seq: this.seq, date: null, local_time: null, weekdays: null, skip: null, phase: 'over', round: 0, checks: 0, until: 0, n: 0 };
      this.alarms.set(id, mark);
      this.say(mark, { type: 'cancelled' });
      return;
    }
    if (rev < alarm.rev || (rev === alarm.rev && alarm.phase === 'over')) return;
    alarm.rev = rev;
    this.finish(alarm, { type: 'cancelled' });
  }

  private say(alarm: LocalAlarm, detail: Detail): void {
    if (alarm.weekdays && !ABOUT_ALL.includes(detail.type)) return this.note(alarm, detail);
    this.queue.push({ event_id: randomBytes(12).toString('hex'), alarm: alarm.id, rev: alarm.rev, n: ++alarm.n, at: Math.max(0, Math.floor(this.now)), ...detail } as unknown as PhoneEvent);
    this.note(alarm, detail);
  }

  private note(alarm: LocalAlarm, detail: { type: Fact['type'] } & Record<string, unknown>): void {
    this.truth.push({ alarm: alarm.id, type: detail.type, time: Math.floor(this.now), ...(detail.reason !== undefined && { reason: String(detail.reason) }), ...(alarm.weekdays && !ABOUT_ALL.includes(detail.type) && { private: true as const }) });
  }

  /** It is over, and the server must know. */
  private finish(alarm: LocalAlarm, detail: Detail): void {
    alarm.phase = 'over';
    alarm.text = null;
    this.say(alarm, detail);
  }

  /** It is over, or only today if it repeats. */
  private end(alarm: LocalAlarm, detail: Detail): void {
    if (!alarm.weekdays) return this.finish(alarm, detail);
    this.note(alarm, detail);
    this.rearm(alarm);
  }

  /** Those missed while it rang or was turned off are looked at one by one, so that each has its line in the history. */
  private rearm(alarm: LocalAlarm): void {
    const next = this.next(alarm, alarm.at);
    Object.assign(alarm, { phase: next === null ? 'over' : 'stored', round: 0, checks: 0, until: 0, at: next ?? alarm.at });
  }

  // ---------- Rings ----------

  /** Everything that is due. It can be called at any moment and any number of times. */
  tick(): void {
    for (const alarm of this.alarms.values()) for (let turn = 0; turn < 40 && this.step(alarm); turn++);
  }

  private step(alarm: LocalAlarm): boolean {
    const { now } = this;
    switch (alarm.phase) {
      case 'stored': {
        if (now < alarm.at) return false;
        const refusal = this.verdict(alarm, now);
        // Only for the first start: the second check can ring later (D49).
        if (now >= (alarm.weekdays ? alarm.at + LIMITS.startWindowMs : alarm.expires_at)) this.end(alarm, alarm.kind === 'now' ? { type: 'refused', reason: 'expired' } : { type: 'not_rung', reason: 'powered_off' });
        else if (refusal) this.end(alarm, { type: 'refused', reason: refusal });
        else this.ring(alarm, 1);
        return true;
      }
      case 'ringing':
        if (now < alarm.until) return false;
        if (alarm.round >= RING.rounds) this.end(alarm, { type: 'no_answer' });
        else {
          alarm.phase = 'gap';
          alarm.until = now + RING.gapMs;
          this.say(alarm, { type: 'round_ended', until: Math.floor(alarm.until) });
        }
        return true;
      case 'gap':
        if (now < alarm.until) return false;
        this.ring(alarm, alarm.round + 1);
        return true;
      case 'check_wait':
        if (now < alarm.until) return false;
        alarm.phase = 'checking';
        alarm.until = now + RING.checkMs;
        return true;
      case 'checking':
        if (now < alarm.until) return false;
        alarm.checks++;
        this.ring(alarm, 1);
        return true;
      default:
        return false;
    }
  }

  private ring(alarm: LocalAlarm, round: number): void {
    Object.assign(alarm, { phase: 'ringing', round, until: this.now + RING.roundMs });
    this.say(alarm, { type: 'ringing', until: Math.floor(alarm.until) });
  }

  /** Milliseconds until there is something to do. */
  untilNext(): number {
    const times = [...this.alarms.values()].filter((a) => a.phase !== 'over' && a.phase !== 'asking').map((a) => (a.phase === 'stored' ? a.at : a.until) - this.now);
    return Math.max(0, Math.min(Infinity, ...times));
  }

  get sounding(): string[] {
    return [...this.alarms.values()].filter((a) => a.phase === 'ringing').map((a) => a.id);
  }

  /** One tap, without a network (D11). */
  stop(id = this.sounding[0]): void {
    const alarm = this.alarms.get(id ?? '');
    if (!alarm || (alarm.phase !== 'ringing' && alarm.phase !== 'gap')) return;
    this.say(alarm, { type: 'stopped' });
    alarm.phase = alarm.checks < RING.checks ? 'check_wait' : 'over';
    alarm.until = this.now + RING.checkAfterMs;
    if (alarm.phase === 'over' && alarm.weekdays) this.rearm(alarm);
  }

  awake(id: string): void {
    const alarm = this.alarms.get(id);
    if (alarm && alarm.phase !== 'over' && alarm.phase !== 'stored' && alarm.phase !== 'asking') this.end(alarm, { type: 'awake' });
  }

  /** The process dies and starts again: the disk stays and a round that was sounding starts over, with the same end. */
  restart(): void {
    this.doubts.clear();
    this.needsSync = true;
    this.tick();
  }

  // ---------- Without a connection ----------

  /** `until`: end of the pause. What is for later stays, as on the server: otherwise it would show as kept and not ring. */
  private silence(from: string | null, until = FOREVER, gone = false): void {
    for (const alarm of this.alarms.values()) {
      if (alarm.phase === 'over' || alarm.from === this.person || (from !== null && alarm.from !== from)) continue;
      const rang = alarm.phase !== 'stored' && alarm.phase !== 'asking';
      if (!rang && (alarm.weekdays ? !gone : alarm.at >= until)) continue;
      if (rang) this.end(alarm, { type: 'stopped' });
      if (rang && !(gone && alarm.weekdays)) continue;
      this.truth.push({ alarm: alarm.id, type: 'silent', time: Math.floor(this.now) });
      alarm.phase = 'over';
    }
  }

  /**
   * Revoked, blocked, paused or cut from another place, for example the web: what is ringing stops, and the second check too
   * (D44). It is told as `stopped`, the same as "Silence". A change of schedule or the end of the permission do not stop it.
   */
  private obey(): void {
    for (const alarm of this.alarms.values()) {
      if (['over', 'stored', 'asking'].includes(alarm.phase) || alarm.from === this.person) continue;
      const grant = this.grants.get(alarm.from);
      if (!grant || this.now < Math.max(grant.paused_until, this.allPausedUntil)) this.end(alarm, { type: 'stopped' });
    }
  }

  /** `401`: the session was closed. What belongs to others goes, also what is ringing, and there is nobody to tell. */
  signedOut(): void {
    for (const [id, alarm] of this.alarms) if (alarm.from !== this.person) this.alarms.delete(id);
    this.grants.clear();
    this.queue = [];
    this.orders = [];
    this.doubts.clear();
    this.needsSync = false;
  }

  /** Only the next time of one that repeats (D50). Whoever set it is not told. */
  skipHere(id: string): void {
    const alarm = this.alarms.get(id);
    if (!alarm?.weekdays || alarm.phase !== 'stored') return;
    const date = localDate(alarm.at, this.zone);
    alarm.skip = date;
    this.rearm(alarm);
    this.orders.push({ name: 'skipAlarm', params: { alarm: id }, body: { date } });
  }

  /** The wall clock rules: everything is calculated again. */
  private moveTo(zone: string): void {
    this.zone = zone;
    for (const alarm of this.alarms.values()) {
      if (alarm.phase !== 'stored' || alarm.date === null) continue;
      if (alarm.weekdays) alarm.at = this.next(alarm, Math.min(this.now, alarm.at - 1)) ?? alarm.at;
      else {
        alarm.at = instantOf(alarm.date, alarm.local_time!, zone);
        alarm.expires_at = alarm.at + LIMITS.startWindowMs;
        this.say(alarm, { type: 'stored', scheduled_for: alarm.at });
      }
    }
  }

  /** Telling at once shares more, so it takes the fingerprint; telling later does not (D57). Not without a network: it changes nothing here. */
  async tellRepeats(repeat_changes: 'later' | 'at_once'): Promise<void> {
    await this.call('updateMe', { body: { repeat_changes }, approve: repeat_changes === 'at_once' });
    this.repeatChanges = repeat_changes;
  }

  async travel(zone: string): Promise<void> {
    this.moveTo(zone);
    await this.call('updateDevice', { body: { zone } });
  }

  revokeHere(person: string): void {
    this.grants.delete(person);
    this.silence(person, FOREVER, true);
    this.orders.push({ name: 'revokeGrant', params: { person } });
  }

  /** "Silence Ana until tomorrow" (D14). What was ringing is told as `stopped`, the same as with "Stop" (D29). */
  silenceHere(person: string, until: number): void {
    const grant = this.grants.get(person);
    if (grant) grant.paused_until = Math.max(grant.paused_until, until);
    this.silence(person, until);
    this.orders.push({ name: 'pausePerson', params: { person }, body: { until } });
  }

  cutAllHere(): void {
    this.pauseAllHere(null);
    this.orders[this.orders.length - 1] = { name: 'cutAll', params: {} };
  }

  pauseAllHere(until: number | null): void {
    // The one that ends later wins, as on the server.
    this.allPausedUntil = Math.max(this.allPausedUntil, until ?? FOREVER);
    this.silence(null, this.allPausedUntil);
    this.orders.push({ name: 'pauseAll', params: {}, body: { until } });
  }

  // ---------- With a connection ----------

  /** First what already happened, then the restrictions, and at the end the complete state. */
  async synchronize(): Promise<Snapshot> {
    let snapshot: Snapshot;
    // Before asking: a message that arrives in the meantime sets it again.
    this.needsSync = false;
    try {
      snapshot = await this.exchange();
    } catch (error) {
      // It cannot be known, so it does not ring.
      this.needsSync = true;
      this.decide(null);
      throw error;
    }
    this.decide(snapshot.seq);
    await this.upload();
    return snapshot;
  }

  private async exchange(): Promise<Snapshot> {
    await this.upload();
    while (this.orders.length > 0) {
      const { name, params, body } = this.orders[0]!;
      try {
        await this.call(name, { params, body });
      } catch (error) {
        // Refused = there is nothing left to restrict. Without a connection, it stays in the queue.
        if (!(error instanceof Refusal)) throw error;
      }
      this.orders.shift();
    }
    const snapshot = await this.sync(this.seq);
    this.apply(snapshot);
    return snapshot;
  }

  async upload(): Promise<void> {
    // Also without events: the server keeps telling the phone about a change until it knows that it is on disk.
    while (this.queue.length > 0 || this.seq > this.confirmed) {
      const { seq } = this;
      const { taken, server_time: time } = await this.call<{ taken: string[]; server_time: number }>('pushEvents', { body: { events: this.queue.slice(0, LIMITS.eventsPerRequest), applied: seq } });
      this.confirmed = seq;
      this.offset = time - this.clock();
      const done = new Set(taken);
      this.queue = this.queue.filter((e) => !done.has(e.event_id));
    }
  }

  apply(s: Snapshot): void {
    this.offset = s.server_time - this.clock();
    // An answer that was overtaken by a newer one.
    if (s.seq < this.seq) return;
    if (this.orders.length === 0) {
      this.grants = new Map(s.links.filter((l) => l.i_allow).map(({ person, i_allow: g }) => [person, {
        settings: g!.settings, expires_at: g!.expires_at, suspended: g!.suspended, paused_until: g!.paused ? (g!.paused.until ?? FOREVER) : 0,
      }]));
      this.allPausedUntil = s.me.paused ? (s.me.paused.until ?? FOREVER) : 0;
      for (const link of s.links) if (!this.names.has(link.person)) this.names.set(link.person, link.name);
      if (this.zone !== s.me.zone) this.moveTo(s.me.zone);
    }
    this.repeatChanges = s.me.repeat_changes;
    const here = new Set<string>();
    for (const item of s.incoming) {
      here.add(item.alarm);
      this.take(item, s);
    }
    for (const alarm of this.alarms.values()) {
      // Only what this snapshot could already know: a newer message may have come in between.
      if (here.has(alarm.id) || alarm.seq > s.seq || (alarm.phase !== 'stored' && alarm.phase !== 'asking') || alarm.from === '') continue;
      if (alarm.phase === 'stored' && this.now >= alarm.at) continue;
      this.finish(alarm, { type: 'cancelled' });
    }
    this.obey();
    this.seq = s.seq;
  }

  private take(item: Incoming, s: Snapshot): void {
    const a = { id: item.alarm, from: item.from, rev: item.rev, kind: item.kind, at: item.at, expires_at: item.expires_at, accepted: item.accepted, has_text: item.has_text, text: item.text, seq: s.seq,
      date: item.date, local_time: item.local_time, weekdays: item.repeat?.weekdays ?? null, skip: item.repeat?.skip ?? null,
    };
    if (item.action === 'remove') return this.remove(item.alarm, item.rev);
    const old = this.alarms.get(a.id);
    if (old?.weekdays && old.phase === 'stored' && old.rev === a.rev && old.skip !== a.skip && this.orders.length === 0) {
      old.skip = a.skip;
      old.at = this.next(old, this.now) ?? old.at;
    }
    if (item.action === 'ring') return this.keep(a, this.now, true);
    if (!old || a.rev > old.rev) this.alarms.set(a.id, { ...a, text: this.textOf(a), phase: 'asking', round: 0, checks: 0, until: 0, n: old?.n ?? 0 });
  }
}
