/** The alarms that ring here. This object is the only authority over them and over who may set them. */
import { LIMITS, MAY_RING_AGAIN, isFinished } from '@wake/contract';
import type { AlarmState, GrantSettings, Incoming, PhoneEvent, Push, RefusalReason, Terms } from '@wake/contract';
import { ApiError } from './errors.ts';
import { DAY_NUMBER } from './core.ts';
import type { AlarmCopy, AlarmRequest, Core, PeerCalls } from './core.ts';
import { FOREVER, inSchedule, mayRing } from './permission.ts';
import type { GrantFacts, Verdict } from './permission.ts';
import { announceTime, clean, nextPush } from './rules.ts';
import { occurrences } from './repeat.ts';
import type { Occurrence } from './repeat.ts';
import { computeState, latest, mergeEvents, trimEvents } from './state.ts';
import type { Computed } from './state.ts';
import { instantOf, localDate, localMinute } from './time.ts';

export interface AlarmRow {
  id: string; sender: string; kind: 'now' | 'at'; rev: number; date: string | null; local_time: string | null; at: number; expires_at: number;
  status: 'awaiting' | 'active' | 'cancelling' | 'withdrawn'; accepted: number; has_text: number; text: string | null; phone: string; created_at: number;
  events: string; state: AlarmState; v: number; changed_at: number; next_at: number | null; sent_at: number; push_at: number | null; tell_at: number | null; seq: number;
  /** JSON, if it repeats: then `at` is the first time and `expires_at` the end of the repetition. */
  weekdays: string | null;
  /** A local day that does not ring. Whoever set it does not know. */
  skip: string | null;
  /** When a change of state that is waiting will be told (`announceTime`). */
  hold_at: number | null;
}
export interface GrantRow {
  person: string; settings: string; granted_at: number; expires_at: number; paused_until: number; suspended: number; warned: number; seq: number;
}

type Draft = Pick<AlarmRow, 'sender' | 'kind' | 'at' | 'date' | 'local_time' | 'weekdays' | 'expires_at' | 'skip'>;

const DAY = 86_400_000;
/** Setting and cancelling over and over does not ring, but it does notify. */
const CREATED_PER_DAY = 10;
/** The same for editing one: each edition is a message to the phone. */
const MOST_REVISIONS = 20;
const PUSH_FORGET_DAYS = 60;

const daysOf = (row: Pick<AlarmRow, 'weekdays'>): number[] | null => (row.weekdays ? (JSON.parse(row.weekdays) as number[]) : null);
const eventsOf = (row: AlarmRow): PhoneEvent[] => JSON.parse(row.events) as PhoneEvent[];
const started = (events: readonly PhoneEvent[]): boolean => events.some((e) => e.type !== 'stored' && e.type !== 'cancelled' && e.type !== 'refused');
/** Of one that repeats. If a phone sends more, the result of a day is not even kept. */
const ABOUT_ALL: ReadonlySet<string> = new Set(['stored', 'refused', 'cancelled']);
/** The phone has nothing left to do with it. */
const settled = (events: readonly PhoneEvent[], rev: number): boolean =>
  events.some((e) => (e.rev >= rev && (e.type === 'cancelled' || e.type === 'refused')) || e.type === 'awake' || e.type === 'no_answer' || e.type === 'not_rung');
const copyOf = (row: AlarmRow): AlarmCopy =>
  ({ rev: row.rev, v: row.v, state: row.state, at: row.at, date: row.date, local_time: row.local_time, has_text: row.has_text === 1, weekdays: daysOf(row), until: row.weekdays ? row.expires_at : null });
/** The last moment at which the phone could still do something with it. */
const lastUse = (row: AlarmRow): number => (row.status === 'cancelling' && !row.weekdays ? row.expires_at + LIMITS.longestRingMs : row.expires_at);
const forgetAt = (row: AlarmRow): number | null =>
  row.weekdays && row.state !== 'cancelled' ? row.expires_at + DAY : isFinished(row.state) ? Math.max(row.changed_at, row.weekdays ? 0 : row.at) + DAY : null;

export class Receiving {
  private readonly core: Core;
  constructor(core: Core) {
    this.core = core;
  }

  private save(row: AlarmRow): void {
    this.core.put('alarms', row);
  }
  private find(id: string): AlarmRow | null {
    return this.core.row<AlarmRow>('SELECT * FROM alarms WHERE id = ?', id);
  }
  private list(): AlarmRow[] {
    return this.core.rows<AlarmRow>('SELECT * FROM alarms');
  }

  /** Computes the state again. If it changed, whoever set the alarm must be told. */
  private refresh(row: AlarmRow): AlarmRow {
    const { state, next } = row.weekdays ? this.repeating(row) : computeState(row, eventsOf(row), this.core.now);
    if (state !== row.state) Object.assign(row, { state, v: row.v + 1, changed_at: this.core.now, tell_at: this.core.now });
    row.next_at = next;
    return row;
  }

  /** Every time it rings from `after` on. */
  private times(row: Pick<AlarmRow, 'date' | 'local_time' | 'weekdays' | 'expires_at' | 'skip'>, after: number, skip: string | null = null): Occurrence[] {
    return occurrences({ date: row.date!, local_time: row.local_time!, weekdays: daysOf(row)!, until: row.expires_at, skip }, this.core.person().zone, after);
  }

  /** One that repeats (D50): only whether it goes on being possible, and never what happened on a day. */
  private repeating(row: AlarmRow): Computed {
    const { now } = this.core;
    const said = latest(eventsOf(row).filter((e) => e.rev >= row.rev));
    if (row.status === 'cancelling' && said?.type === 'cancelled') return { state: 'cancelled', next: null };
    if (now >= row.expires_at) return { state: 'unavailable', next: null };
    if (row.status === 'cancelling') return { state: 'cancel_pending', next: row.expires_at };
    if (row.status === 'awaiting') return { state: 'awaiting_approval', next: row.expires_at };
    // What the friend skips is not taken into account: it would be seen from here.
    const times = this.times(row, now);
    const allowed = times.map(({ at }) => this.verdict({ sender: row.sender, kind: 'at', at, accepted: 1 }) === 'ring');
    const going = row.status === 'active' && (said === null || said.type === 'stored');
    const state = !going || allowed[0] === false ? 'unavailable' : said ? 'stored' : 'sent';
    // The day on which a pause or the permission ends in the middle of the repetition.
    const turn = going ? allowed.findIndex((a) => a !== allowed[0]) : -1;
    const next = turn > 0 ? times[turn - 1]!.at : row.expires_at;
    const quiet = state !== row.state && [state, row.state].every((s) => s === 'stored' || s === 'unavailable');
    // What is already waiting keeps its hour, whatever is chosen later (D57).
    const { zone, repeat_changes: told } = this.core.person();
    row.hold_at = quiet ? (row.hold_at ?? (told === 'at_once' ? now : announceTime(now, times[0]?.at ?? null, zone))) : null;
    if (row.hold_at === null || now >= row.hold_at) {
      row.hold_at = null;
      return { state, next };
    }
    return { state: row.state, next: Math.min(row.hold_at, next) };
  }

  /** A new version that the phone must receive and confirm. */
  private send(row: AlarmRow, seq: number, push = true): void {
    Object.assign(row, { rev: row.rev + 1, seq, sent_at: this.core.now, push_at: push ? this.core.now : null });
  }

  // ---------- Permission ----------

  grant(person: string): GrantRow | null {
    const linked = this.core.row(`SELECT 1 AS found FROM links WHERE person = ? AND state = 'active'`, person);
    return linked ? this.core.row<GrantRow>('SELECT * FROM grants WHERE person = ?', person) : null;
  }

  private facts(sender: string): GrantFacts | null {
    const row = this.grant(sender);
    if (!row) return null;
    const settings = JSON.parse(row.settings) as GrantSettings;
    return { ...settings, expires_at: row.expires_at, paused_until: row.paused_until, all_paused_until: this.core.person().paused_until, suspended: row.suspended === 1 };
  }

  private verdict(row: Pick<AlarmRow, 'sender' | 'kind' | 'at' | 'accepted'>, facts = this.facts(row.sender), fromWeb = false): Verdict {
    const { zone } = this.core.person();
    const alarm = { kind: row.kind, at: row.at, accepted: row.accepted === 1 };
    if (row.sender !== this.core.id) return mayRing(facts, alarm, zone);
    // An alarm that I set for myself needs no permission. But from a web session, which could be stolen, not even my own
    // alarms ring at night without accepting them on the phone.
    return fromWeb ? mayRing({ mode: 'allow', wake_now: true, start_min: 300, end_min: 1320, expires_at: FOREVER, paused_until: 0, all_paused_until: 0, suspended: false }, alarm, zone) : 'ring';
  }

  /** The phone can receive and ring, as far as the server knows. */
  private phoneReady(days: number): boolean {
    const phone = this.core.ringer();
    return phone !== null && phone.push !== null && phone.ready === 1 && phone.seen_day >= DAY_NUMBER(this.core.now) - days;
  }

  /** Alarms that are no longer allowed stop here. Whoever set them sees `unavailable`, always the same. */
  review(fromPhone: boolean, sender: string | null = null): void {
    for (const row of this.list()) {
      if (sender !== null && row.sender !== sender) continue;
      if (row.sender === this.core.id && this.core.person().ringer) continue;
      if (row.status !== 'awaiting' && row.status !== 'active') continue;
      if (this.core.now >= row.expires_at || started(eventsOf(row))) continue;
      const { ringer } = this.core.person();
      if (row.weekdays && row.status === 'active' && ringer && this.grant(row.sender)) {
        // A pause does not end it: only the days inside the pause do not ring.
        const before = JSON.stringify(row);
        if (JSON.stringify(this.refresh(row)) !== before) this.save(row);
        continue;
      }
      const at = row.weekdays ? (this.times(row, this.core.now)[0]?.at ?? row.at) : row.at;
      const verdict = ringer ? this.verdict({ ...row, at }) : 'no_permission';
      if (verdict === 'ring' || (verdict === 'ask' && row.status === 'awaiting')) continue;
      this.withdraw(row, fromPhone);
    }
  }

  private withdraw(row: AlarmRow, fromPhone: boolean): void {
    row.status = 'withdrawn';
    row.text = null;
    this.send(row, this.core.touch(), !fromPhone);
    this.save(this.refresh(row));
  }

  // ---------- From whoever sets it ----------

  /** Inside a transaction: checking and keeping it are one step, so of many simultaneous requests only one passes (S7). */
  create(sender: string, request: AlarmRequest): PeerCalls['create_alarm']['out'] {
    const { core } = this;
    const known = this.find(request.id);
    if (known) return known.sender === sender ? { ok: true, copy: copyOf(known) } : { ok: false, reason: null };
    if (core.row('SELECT 1 AS found FROM never WHERE id = ?', request.id)) return { ok: false, reason: null };
    const { zone } = core.person();
    const now = core.now;
    const own = sender === core.id;
    const weekdays = request.weekdays && JSON.stringify(request.weekdays);
    const repetition = weekdays === null ? null : { date: request.date, local_time: request.local_time, weekdays, expires_at: now + LIMITS.repeatMs, skip: null };
    const first = repetition && this.times(repetition, now)[0];
    if (repetition && !first) return { ok: false, reason: 'limit_reached' };
    const at = request.kind === 'now' ? request.asked_at : (first?.at ?? instantOf(request.date!, request.local_time!, zone));
    const expires = repetition?.expires_at ?? at + LIMITS.startWindowMs;
    if (request.kind === 'at' && at <= now) return { ok: false, reason: 'in_past' };
    if (at > now + LIMITS.daysAhead * DAY) return { ok: false, reason: 'limit_reached' };
    // It waited in a queue for too long: ringing now would be a surprise.
    if (now >= expires) return { ok: false, reason: null };

    const facts = this.facts(sender);
    const grant = own ? null : this.grant(sender);
    // Using a permission renews it (D8).
    const renewed = facts && now < facts.expires_at && (JSON.parse(grant!.settings) as GrantSettings).lasts === 'idle_90d' ? now + LIMITS.grantIdleMs : null;
    if (facts && renewed) facts.expires_at = renewed;
    const draft = { sender, kind: request.kind, at, accepted: 0, date: request.date, local_time: request.local_time, weekdays, expires_at: expires, skip: null };
    const once = this.verdict(draft, facts, request.from_web);
    // One that repeats always needs an answer, also inside the schedule (S6, D50).
    const verdict = repetition && once === 'ring' ? 'ask' : once;

    const reason = this.refusal(draft, verdict, request);
    if (reason !== undefined) return { ok: false, reason };

    const allowsText = own || (JSON.parse(grant!.settings) as GrantSettings).allow_text;
    const text = allowsText && request.text ? clean(request.text) || null : null;
    const waits = verdict === 'ask';
    const seq = waits ? core.touchPhone(false) : core.touch();
    if (renewed && renewed - grant!.expires_at > DAY) core.run('UPDATE grants SET expires_at = ?, warned = 0 WHERE person = ?', renewed, sender);
    const row: AlarmRow = {
      id: request.id, sender, kind: request.kind, rev: 1, date: request.date, local_time: request.local_time, at, expires_at: expires,
      status: waits ? 'awaiting' : 'active', accepted: 0, has_text: text ? 1 : 0, text, phone: core.person().ringer!, created_at: now,
      events: '[]', state: 'sent', v: 1, changed_at: now, next_at: null, sent_at: now, push_at: waits ? null : now, tell_at: null, seq, weekdays, skip: null, hold_at: null,
    };
    this.refresh(row);
    row.tell_at = null;
    this.save(row);
    return { ok: true, copy: copyOf(row) };
  }

  /**
   * Undefined = it can be set; null = "not available now", without saying why.
   * What they can see for themselves goes first and only depends on what they know. If a pause changed the answer at an
   * hour when nothing rings, it could be discovered without waking anybody (S18, D29).
   */
  private refusal(draft: Draft, verdict: Verdict, request: Pick<AlarmRequest, 'id' | 'terms'>): RefusalReason | null | undefined {
    const { core } = this;
    const now = core.now;
    const own = draft.sender === core.id;
    const rows = this.list();
    if (!own) {
      const seen = this.visibleRefusal(draft, rows.filter((r) => r.sender === draft.sender && r.id !== request.id), request);
      if (seen !== undefined) return seen;
    }
    if (verdict === 'no_permission' || verdict === 'expired' || verdict === 'paused' || !this.phoneReady(PUSH_FORGET_DAYS)) return null;
    if (verdict === 'outside_schedule') return 'outside_schedule';
    // Only the web sends them here: those of the phone itself never come to the server (D47).
    if (own) return rows.filter((r) => r.sender === core.id && r.id !== request.id && !isFinished(r.state)).length >= LIMITS.pendingPerPerson ? 'limit_reached' : undefined;
    if (draft.kind === 'at') return undefined;
    if (now < Math.max(0, ...rows.filter((r) => r.state === 'awake').map((r) => r.changed_at + LIMITS.awakeQuietMs))) return null;
    const { zone, now_total: total } = core.person();
    const today = localDate(now, zone);
    const nows = rows.filter((r) => r.kind === 'now' && r.sender !== core.id && localDate(r.created_at, zone) === today);
    return nows.length >= total ? null : undefined;
  }

  private visibleRefusal(draft: Draft, theirs: AlarmRow[], { terms }: Pick<AlarmRequest, 'terms'>): RefusalReason | null | undefined {
    const { now } = this.core;
    const { zone } = this.core.person();
    if (!terms) return null;
    const grant = this.grant(draft.sender);
    const real = grant ? (JSON.parse(grant.settings) as GrantSettings) : terms;
    if (draft.kind === 'now') {
      if (terms.mode === 'ask' || !terms.wake_now) return null;
      if (!inSchedule(localMinute(now, zone), terms.start_min, terms.end_min)) return 'outside_schedule';
      const today = localDate(now, zone);
      const nows = theirs.filter((r) => r.kind === 'now');
      if (nows.filter((r) => localDate(r.created_at, zone) === today).length >= Math.min(terms.now_per_day, real.now_per_day)) return 'limit_reached';
      return nows.some((r) => !isFinished(r.state) || now < r.changed_at + LIMITS.nowGapMs) ? 'too_soon' : undefined;
    }
    // One that repeats and is over, but has not been told so yet, still counts: otherwise the difference would tell it.
    const live = theirs.filter((r) => r.kind === 'at' && (r.status === 'awaiting' || r.status === 'active' || (r.weekdays !== null && r.state === 'stored')));
    const days = (r: Draft): Occurrence[] => (r.weekdays ? this.times(r, now - DAY) : [{ date: r.date!, at: r.at }]);
    const taken = live.map(days);
    const wanted = days(draft);
    const most = Math.min(terms.alarms_per_day, real.alarms_per_day);
    if (wanted.some(({ date }) => taken.filter((t) => t.some((o) => o.date === date)).length >= most)) return 'limit_reached';
    if (live.filter((r) => !isFinished(r.state)).length >= LIMITS.pendingPerPerson) return 'limit_reached';
    if (theirs.filter((r) => r.kind === 'at' && r.created_at > now - DAY).length >= CREATED_PER_DAY) return 'limit_reached';
    return taken.flat().some((o) => wanted.some((n) => Math.abs(o.at - n.at) < LIMITS.alarmGapMs)) ? 'too_close' : undefined;
  }

  update(sender: string, o: PeerCalls['update_alarm']['in']): PeerCalls['update_alarm']['out'] {
    const { core } = this;
    const row = this.find(o.id);
    if (!row || row.sender !== sender) return { ok: false, reason: 'finished', copy: null };
    const no = (reason: Extract<PeerCalls['update_alarm']['out'], { ok: false }>['reason']) => ({ ok: false as const, reason, copy: copyOf(row) });
    if (row.weekdays && row.status === 'cancelling') return { ok: false, reason: 'finished', copy: null };
    // It was accepted as it is. The same answer whether it goes on or not, and without a copy: neither tells anything.
    if (row.weekdays && row.status !== 'awaiting') return { ok: false, reason: row.accepted ? 'needs_acceptance' : 'unavailable', copy: null };
    // What was already told as over does not come back: it would ring without being on any list.
    if (row.status === 'withdrawn' || row.state === 'unavailable') return no('unavailable');
    if (isFinished(row.state)) return no('finished');
    if (row.kind !== 'at' || row.status === 'cancelling' || (!row.weekdays && core.now >= row.at) || started(eventsOf(row))) return no('finished');
    if (row.rev !== o.base_rev) return no('conflict');
    if (row.rev >= MOST_REVISIONS) return no('limit_reached');
    const weekdays = row.weekdays && JSON.stringify(o.weekdays ?? daysOf(row));
    const next = { ...row, date: o.date, local_time: o.local_time, weekdays };
    // The end does not move.
    const first = weekdays ? this.times(next, core.now)[0] : null;
    if (weekdays && !first) return no('limit_reached');
    const at = first?.at ?? instantOf(o.date, o.local_time, core.person().zone);
    if (at <= core.now) return no('in_past');
    if (at > core.now + LIMITS.daysAhead * DAY) return no('limit_reached');
    const once = this.verdict({ sender, kind: 'at', at, accepted: 0 }, undefined, o.from_web);
    const verdict = weekdays && once === 'ring' ? 'ask' : once;
    // The old version may already be on the phone, so an edit cannot go back to waiting for an answer: that needs a new alarm.
    if (verdict === 'ask' && row.status === 'active') return no('outside_schedule');
    const reason = this.refusal({ ...next, at }, verdict, { id: row.id, terms: o.terms });
    if (reason !== undefined) return no(reason ?? 'unavailable');
    const allowsText = sender === core.id || (JSON.parse(this.grant(sender)!.settings) as GrantSettings).allow_text;
    if (o.text !== undefined) {
      row.text = allowsText && o.text ? clean(o.text) || null : null;
      row.has_text = row.text ? 1 : 0;
    }
    Object.assign(row, { date: o.date, local_time: o.local_time, at, expires_at: weekdays ? row.expires_at : at + LIMITS.startWindowMs, weekdays, accepted: 0 });
    if (verdict === 'ring') row.status = 'active';
    this.send(row, row.status === 'awaiting' ? core.touchPhone(false) : core.touch(), row.status === 'active');
    this.save(this.refresh(row));
    return { ok: true, copy: copyOf(row) };
  }

  cancel(sender: string, id: string): PeerCalls['cancel_alarm']['out'] {
    const { core } = this;
    const row = this.find(id);
    if (!row) {
      core.run('DELETE FROM never WHERE at < ?', core.now - DAY);
      core.run('INSERT OR IGNORE INTO never (id, at) VALUES (?, ?)', id, core.now);
    }
    if (!row || row.sender !== sender) return { ok: false, copy: null };
    if (row.status === 'cancelling') return { ok: true, copy: copyOf(row) };
    const over = row.weekdays
      ? this.core.now >= row.expires_at
      : isFinished(row.state) && !(MAY_RING_AGAIN.includes(row.state) && this.core.now < row.expires_at + LIMITS.longestRingMs);
    if (over) return { ok: false, copy: copyOf(row) };
    row.status = 'cancelling';
    row.text = null;
    this.send(row, this.core.touch());
    this.save(this.refresh(row));
    return { ok: true, copy: copyOf(row) };
  }

  usedToday(sender: string): number {
    const { zone } = this.core.person();
    const today = localDate(this.core.now, zone);
    return this.list().filter((r) => r.kind === 'now' && r.sender === sender && localDate(r.created_at, zone) === today).length;
  }

  /** Coarse on purpose: a signal today or yesterday, never when. And only about the phone: a pause must not be seen here (S18, S19, D29). */
  ready(): boolean {
    return this.phoneReady(1);
  }

  // ---------- From whoever receives ----------

  accept(id: string): void {
    const row = this.find(id);
    if (!row) throw new ApiError('not_found');
    if (row.status === 'active' && row.accepted) return;
    const next = row.weekdays ? this.times(row, this.core.now)[0]?.at : this.core.now < row.at ? row.at : undefined;
    if (row.status !== 'awaiting' || next === undefined) throw new ApiError('finished');
    row.at = next;
    if (this.verdict({ ...row, accepted: 1 }) !== 'ring') throw new ApiError('unavailable');
    row.status = 'active';
    row.accepted = 1;
    this.send(row, this.core.touch());
    this.save(this.refresh(row));
  }

  decline(id: string, fromPhone: boolean): void {
    const row = this.find(id);
    if (!row) throw new ApiError('not_found');
    if (row.status === 'withdrawn') return;
    if (row.status === 'cancelling' || (row.weekdays ? this.core.now >= row.expires_at : isFinished(row.state)) || started(eventsOf(row))) throw new ApiError('finished');
    this.withdraw(row, fromPhone);
  }

  /** Only the next time, and whoever set it is not told: it would be the result of a day (D50). */
  skip(id: string, date: string | null, caller: { approved: boolean; rings: boolean }): void {
    const { core } = this;
    const row = this.find(id);
    if (!row?.weekdays || row.status === 'withdrawn') throw new ApiError('not_found');
    const next = this.times(row, core.now)[0];
    if (row.status !== 'active' || !next) throw new ApiError('finished');
    if (date === null) {
      if (row.skip === null || row.skip < next.date) return;
      if (!caller.approved || !caller.rings) throw new ApiError(caller.rings ? 'approval_required' : 'phone_only');
    } else {
      // Made without a network, and that day has already passed.
      if (date < next.date || date === row.skip) return;
      if (date > next.date) throw new ApiError('conflict');
    }
    core.run('UPDATE alarms SET skip = ? WHERE id = ?', date, id);
    core.touchPhone(caller.rings && date !== null);
  }

  /** Only the phone that has the alarm can say anything about it. The rest is ignored, but answered, so that it is not sent again. */
  events(device: string, events: readonly PhoneEvent[]): void {
    const groups = Map.groupBy(events, (e) => e.alarm);
    for (const [id, group] of groups) {
      const row = this.find(id);
      if (!row || row.phone !== device) continue;
      const before = eventsOf(row);
      const merged = mergeEvents(before, group.filter((e) => e.rev <= row.rev && (!row.weekdays || ABOUT_ALL.has(e.type))));
      if (merged === before) continue;
      row.events = JSON.stringify(trimEvents(merged, LIMITS.eventsPerAlarm));
      if (this.confirmed(row)) row.push_at = null;
      this.save(this.refresh(row));
    }
  }

  private confirmed(row: AlarmRow): boolean {
    const events = eventsOf(row);
    return row.status === 'active' ? events.some((e) => e.rev >= row.rev) : settled(events, row.rev);
  }

  /** The phone wrote to disk everything up to `seq`: the text is no longer needed here (S44). */
  applied(device: string, seq: number): void {
    const { core } = this;
    const row = core.device(device)!;
    if (seq > row.applied && seq <= core.person().seq) core.run('UPDATE devices SET applied = ? WHERE id = ?', seq, device);
    if (core.person().ringer !== device) return;
    const { phone_seq: needed, phone_push_at: pending } = core.person();
    if (pending !== null && seq >= needed) core.run('UPDATE person SET phone_push_at = NULL');
    if (core.row('SELECT 1 AS found FROM alarms WHERE text IS NOT NULL AND seq <= ?', seq)) core.run('UPDATE alarms SET text = NULL WHERE text IS NOT NULL AND seq <= ?', seq);
  }

  incoming(device: string): Incoming[] {
    const { core } = this;
    const { ringer } = core.person();
    // An old phone only gets what it still has to delete.
    const old = core.device(device)!.kind === 'android' && ringer !== device;
    const list: Incoming[] = [];
    for (const row of this.list()) {
      const active = row.status === 'active' || row.status === 'awaiting';
      if (core.now >= lastUse(row) || settled(eventsOf(row), row.rev)) continue;
      // The account of whoever set it is gone: what is not here, the phone deletes.
      if (row.sender === '' || (active ? old || (ringer === device && row.phone !== device) : row.phone !== device)) continue;
      list.push({
        alarm: row.id, from: row.sender, rev: row.rev, action: row.status === 'active' ? 'ring' : row.status === 'awaiting' ? 'ask' : 'remove',
        kind: row.kind, date: row.date, local_time: row.local_time, at: row.at, expires_at: row.expires_at, accepted: row.accepted === 1,
        repeat: row.weekdays ? { weekdays: daysOf(row)!, skip: row.skip } : null,
        has_text: row.has_text === 1, text: ringer === device ? row.text : null,
      });
    }
    return list;
  }

  zoneChanged(): void {
    const { zone } = this.core.person();
    for (const row of this.list()) {
      if (row.weekdays) {
        this.save(this.refresh(row));
        continue;
      }
      if (row.kind !== 'at' || isFinished(row.state) || started(eventsOf(row))) continue;
      const at = instantOf(row.date!, row.local_time!, zone);
      Object.assign(row, { at, expires_at: at + LIMITS.startWindowMs });
      this.save(this.refresh(row));
    }
  }

  /** Another phone rings from now on: what the previous one confirmed no longer counts. */
  phoneChanged(device: string): void {
    for (const row of this.list()) {
      if (row.phone === device || this.core.now >= row.expires_at || started(eventsOf(row))) continue;
      // Cancelled or withdrawn: only the phone that had it can confirm that it will not ring (S39). The new one never did.
      // And what the old one refused is over.
      if ((row.status !== 'active' && row.status !== 'awaiting') || settled(eventsOf(row), row.rev)) continue;
      row.phone = device;
      if (row.status === 'active') this.send(row, this.core.touch());
      this.save(this.refresh(row));
    }
  }

  /** The phone that rings has another address: what was waiting when the old one stopped working is sent again. */
  addressChanged(device: string): void {
    const { core } = this;
    for (const row of this.list()) {
      if (row.phone !== device || row.status === 'awaiting' || core.now >= lastUse(row) || this.confirmed(row)) continue;
      core.run('UPDATE alarms SET push_at = ? WHERE id = ?', core.now, row.id);
    }
    if (core.device(device)!.applied < core.person().phone_seq) core.run('UPDATE person SET phone_push_at = ?', core.now);
  }

  /** Without their name or anything that leads to them (S43). */
  forgetPerson(person: string): void {
    this.review(false, person);
    for (const row of this.list()) {
      if (row.sender !== person) continue;
      if (row.push_at === null || this.core.now >= row.expires_at) this.core.run('DELETE FROM alarms WHERE id = ?', row.id);
      else this.save({ ...row, sender: '', tell_at: null });
    }
  }

  // ---------- Time ----------

  tick(): void {
    const { core } = this;
    const now = core.now;
    for (const row of this.list()) {
      const forget = forgetAt(row);
      if (forget !== null && now >= forget) core.run('DELETE FROM alarms WHERE id = ?', row.id);
      else if (row.next_at !== null && now >= row.next_at) this.save(this.refresh(row));
      else if (row.text !== null && now >= row.at + DAY) this.save({ ...row, text: null });
    }
    for (const grant of core.rows<GrantRow>('SELECT * FROM grants WHERE warned = 0 AND expires_at <= ?', now + LIMITS.grantWarningMs)) {
      core.run('UPDATE grants SET warned = 1 WHERE person = ?', grant.person);
      if ((JSON.parse(grant.settings) as GrantSettings).lasts === 'idle_90d' && now < grant.expires_at) core.addNotice('grant_expiring', grant.person, null);
    }
    core.run(`UPDATE devices SET push = NULL WHERE push IS NOT NULL AND seen_day < ?`, DAY_NUMBER(now) - PUSH_FORGET_DAYS);
  }

  nextWake(): (number | null)[] {
    const times = this.list().flatMap((r) => [r.next_at, r.push_at, r.tell_at, r.text === null ? null : r.at + DAY, forgetAt(r)]);
    const grants = this.core.rows<GrantRow>('SELECT * FROM grants WHERE warned = 0').map((g) => g.expires_at - LIMITS.grantWarningMs);
    const phones = this.core.rows<{ seen_day: number }>('SELECT seen_day FROM devices WHERE push IS NOT NULL').map((d) => (d.seen_day + PUSH_FORGET_DAYS + 1) * DAY);
    return [...times, ...grants, ...phones];
  }

  // ---------- Deliveries ----------

  /** Everything whose time has come, for `Person.deliver`. */
  due(): { tell: AlarmRow[]; push: AlarmRow[] } {
    const now = this.core.now;
    const rows = this.list();
    return { tell: rows.filter((r) => r.tell_at !== null && r.tell_at <= now), push: rows.filter((r) => r.push_at !== null && r.push_at <= now) };
  }

  copy = copyOf;

  told(id: string, v: number, ok: boolean): void {
    if (ok) this.core.run('UPDATE alarms SET tell_at = NULL WHERE id = ? AND v = ?', id, v);
    else this.core.run('UPDATE alarms SET tell_at = ? WHERE id = ? AND v = ?', this.core.now + 15_000, id, v);
  }

  /** Null: nothing to send any more. */
  async pushAlarm(id: string): Promise<void> {
    const { core } = this;
    const row = this.find(id);
    if (!row || row.push_at === null) return;
    const phone = core.device(row.phone);
    const now = core.now;
    const end = lastUse(row);
    const over = now >= end || !phone?.push || this.confirmed(row);
    row.push_at = over ? null : nextPush(row.kind, row.sent_at, row.at, end, now);
    // Written before sending: if this dies in the middle, the next attempt is already scheduled.
    core.run('UPDATE alarms SET push_at = ? WHERE id = ?', row.push_at, id);
    if (over) return;
    const common = { alarm: row.id, rev: String(row.rev), expires_at: String(row.expires_at) };
    const data: Record<string, string> = row.status === 'active'
      ? {
          type: 'alarm', ...common, sender: row.sender, kind: row.kind, at: String(row.at), accepted: String(row.accepted), has_text: String(row.has_text),
          ...(row.date !== null && { date: row.date, local_time: row.local_time! }),
          ...(row.weekdays && { weekdays: daysOf(row)!.join(',') }),
          ...(row.skip !== null && { skip: row.skip }),
        }
      : { type: 'remove', ...common };
    const target = JSON.parse(phone.push!) as Push;
    const result = await core.ports.push.send({ target, data: core.message(data), ttlMs: end - now, urgent: true });
    if (result === 'unregistered') this.pushGone(phone.id, phone.push!);
  }

  /** Permissions or proposals changed: until the phone says that it applied them. */
  async pushSync(): Promise<void> {
    const { core } = this;
    if (!core.exists()) return;
    const { phone_push_at: due, phone_since: since } = core.person();
    const phone = core.ringer();
    if (due === null || due > core.now) return;
    const next = phone?.push ? nextPush('now', since, since, since + LIMITS.startWindowMs, core.now) ?? nextPush('at', since, since + 7 * DAY, since + 7 * DAY, core.now) : null;
    core.run('UPDATE person SET phone_push_at = ?', next);
    if (!phone?.push) return;
    const result = await core.ports.push.send({ target: JSON.parse(phone.push) as Push, data: core.message({ type: 'sync' }), ttlMs: DAY, urgent: true });
    if (result === 'unregistered') this.pushGone(phone.id, phone.push);
  }

  private pushGone(device: string, push: string): void {
    this.core.run('UPDATE devices SET push = NULL WHERE id = ? AND push = ?', device, push);
  }
}
