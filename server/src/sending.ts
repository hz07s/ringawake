/** The alarms that this person set for others: a read-only copy that follows what each receiver's object says. */
import { LIMITS, MAY_RING_AGAIN, PUSHED_STATES, isFinished } from '@wake/contract';
import type { AlarmState, CreateAlarm, CreatedAlarms, Outgoing, Terms } from '@wake/contract';
import { utf8, sha256, toHex } from './bytes.ts';
import type { AlarmCopy, AlarmRequest, Core, PeerCall, PeerCalls } from './core.ts';
import { ApiError, logFailure } from './errors.ts';
import { noticeTime } from './rules.ts';

export interface OutgoingRow {
  id: string; person: string; group_id: string | null; kind: 'now' | 'at'; rev: number; date: string | null; local_time: string | null; at: number;
  has_text: number; state: AlarmState; v: number; handed: number; created_at: number; hide_at: number | null; forget_at: number | null; notice_at: number | null;
  weekdays: string | null; until: number | null;
}

const viewOf = (r: OutgoingRow): Outgoing => ({
  alarm: r.id, group: r.group_id, to: r.person, kind: r.kind, rev: r.rev, date: r.date, local_time: r.local_time, at: r.at, has_text: r.has_text === 1, state: r.state,
  repeat: r.weekdays === null ? null : { weekdays: JSON.parse(r.weekdays) as number[], until: r.until! },
});

export class Sending {
  private readonly core: Core;
  /** Creations whose answer has not come back yet, by alarm. */
  private readonly creating = new Map<string, Promise<unknown>>();
  constructor(core: Core) {
    this.core = core;
  }

  private terms(person: string): Terms | null {
    const row = this.core.row<{ terms: string | null }>(`SELECT terms FROM links WHERE person = ? AND state = 'active'`, person);
    return row?.terms ? (JSON.parse(row.terms) as Terms) : null;
  }

  private find(id: string): OutgoingRow | null {
    return this.core.row<OutgoingRow>('SELECT * FROM outgoing WHERE id = ?', id);
  }
  private visible(r: OutgoingRow): boolean {
    return r.hide_at === null || this.core.now < r.hide_at;
  }
  list(): Outgoing[] {
    return this.core.rows<OutgoingRow>('SELECT * FROM outgoing').filter((r) => this.visible(r)).map(viewOf);
  }
  stateOf = (id: string): AlarmState | null => this.find(id)?.state ?? null;
  private own(id: string): OutgoingRow {
    const row = this.find(id);
    if (!row || !this.visible(row)) throw new ApiError('not_found');
    return row;
  }

  /**
   * To another person's object. If an older message is still waiting for the same person, this one waits behind it:
   * a cancellation must never overtake its creation. Null = it is in the queue.
   */
  private async ask<K extends PeerCall>(person: string, type: K, data: PeerCalls[K]['in'], expires: number): Promise<{ answer: PeerCalls[K]['out'] } | null> {
    if (!this.core.row('SELECT 1 AS found FROM outbox WHERE person = ?', person)) {
      try {
        return { answer: await this.core.ports.call(person, { type, from: this.core.id, data }) };
      } catch (error) {
        logFailure('delivery', error);
      }
    }
    this.core.person();
    this.core.change(() => this.core.post(person, type, data, expires));
    return null;
  }

  async create(body: CreateAlarm, fromWeb: boolean): Promise<CreatedAlarms> {
    const { core } = this;
    const now = core.now;
    const to = [...new Set(body.to)];
    const digest = toHex(await sha256(utf8(JSON.stringify(body))));
    const known = core.row<{ body: string; answer: string | null }>('SELECT body, answer FROM requests WHERE id = ?', body.request_id);
    if (known && known.body !== digest) throw new ApiError('conflict');
    if (known?.answer) {
      const { group, results } = JSON.parse(known.answer) as CreatedAlarms;
      // As it is now, not as it was then: whoever repeats it did not get the first answer (D62).
      const present = results.map((result): CreatedAlarms['results'][number] => {
        if (!result.alarm) return result;
        const row = this.find(result.alarm.alarm);
        return row && this.visible(row) ? { ...result, alarm: viewOf(row), state: row.state } : { ...result, alarm: null, state: 'unavailable' };
      });
      return { group, results: present, server_time: now };
    }

    // The same request always gives the same identifiers, so a double tap reaches the same alarm (S7).
    const derive = async (text: string) => toHex((await sha256(utf8(`${core.id}\n${body.request_id}\n${text}`))).subarray(0, 16));
    const group = to.length > 1 ? await derive('group') : null;
    const when = body.kind === 'at' ? { date: body.date, local_time: body.local_time } : { date: null, local_time: null };
    const weekdays = body.kind === 'at' ? (body.repeat?.weekdays ?? null) : null;
    const requests = await Promise.all(to.map(async (person) => ({
      person, request: { id: await derive(person), terms: this.terms(person), group, kind: body.kind, ...when, text: body.text ?? null, asked_at: now, from_web: fromWeb, weekdays } satisfies AlarmRequest,
    })));
    const linked = (person: string) => person === core.id || core.row(`SELECT 1 AS found FROM links WHERE person = ? AND state = 'active'`, person) !== null;

    // Kept before asking: if anything fails from here on, it shows as "sending" and then as "not delivered", never as nothing.
    core.change(() => {
      if (!known) core.run('INSERT OR IGNORE INTO requests (id, body, answer, created_at) VALUES (?, ?, NULL, ?)', body.request_id, digest, now);
      for (const { person, request } of requests) {
        if (!linked(person) || this.find(request.id)) continue;
        core.put('outgoing', {
          id: request.id, person, group_id: group, kind: body.kind, rev: 1, ...when, at: now, has_text: 0, state: 'sent', v: 0, handed: 0,
          created_at: now, hide_at: null, forget_at: null, notice_at: null,
          weekdays: weekdays && JSON.stringify(weekdays), until: weekdays && now + LIMITS.repeatMs,
        } satisfies OutgoingRow);
      }
      core.touch();
    });

    const results = await Promise.all(requests.map(async ({ person, request }): Promise<CreatedAlarms['results'][number]> => {
      const refused = { to: person, alarm: null, state: 'unavailable' as const, reason: null };
      if (!linked(person)) return refused;
      const asking = this.ask(person, 'create_alarm', request, now + LIMITS.startWindowMs);
      this.creating.set(request.id, asking);
      const reply = await asking.finally(() => this.creating.delete(request.id));
      core.person();
      if (reply && !reply.answer.ok) {
        core.change(() => core.run('DELETE FROM outgoing WHERE id = ?', request.id));
        return { ...refused, reason: reply.answer.reason };
      }
      if (reply?.answer.ok) core.change(() => this.follow(request.id, (reply.answer as { copy: AlarmCopy }).copy));
      const row = this.find(request.id);
      return row ? { to: person, alarm: viewOf(row), state: row.state, reason: null } : refused;
    }));
    const answer: CreatedAlarms = { group, results, server_time: now };
    core.change(() => core.run('UPDATE requests SET answer = ? WHERE id = ?', JSON.stringify(answer), body.request_id));
    return answer;
  }

  /** What the receiver's object says. Its version decides, not the order of arrival. */
  follow(id: string, copy: AlarmCopy): void {
    const { core } = this;
    const row = this.find(id);
    // `cancel_pending` may have been put here, while the receiver did not answer. If it answers that it was over, that is true.
    const older = row && (copy.v < row.v || (copy.v === row.v && row.state !== 'cancel_pending'));
    if (!row || (row.handed && older && copy.rev <= row.rev)) return;
    if (row.weekdays) return this.followRepeating(row, copy);
    const now = core.now;
    const first = !row.handed;
    // The zone of the receiver is not followed: if they travel, that is not our business. Only an edit moves the time.
    if (first || copy.rev !== row.rev) Object.assign(row, { at: copy.at, date: copy.date, local_time: copy.local_time, has_text: copy.has_text ? 1 : 0 });
    const changed = first || copy.state !== row.state;
    const moved = first || (copy.rev !== row.rev && !isFinished(copy.state));
    // Withdrawing an alarm raises its version and a refusal of the phone does not: seeing it would tell one from the other (S18).
    Object.assign(row, { handed: 1, rev: copy.state === 'unavailable' ? row.rev : copy.rev, v: copy.v, state: copy.state });
    if (row.kind === 'at' && moved) row.notice_at = this.noticeAt(row, now);
    if (changed && isFinished(copy.state) && row.hide_at === null) this.finish(row, now);
    if (copy.state === 'unavailable' && row.kind === 'at' && now < row.at && row.notice_at === null) core.addNotice('will_not_ring', row.person, row.id);
    this.save(row);
    if (changed && !first) this.show(row);
  }

  /**
   * One that repeats (D50). `unavailable` is not its end, and it stays on the list until the end of the repetition: if a revoked
   * one disappeared before a paused one, the difference would tell which it was. The version is not shown for the same reason.
   */
  private followRepeating(row: OutgoingRow, copy: AlarmCopy): void {
    const { core } = this;
    const { now } = core;
    const first = !row.handed;
    const before = row.state;
    const accepted = ['stored', 'unavailable', 'cancel_pending', 'cancelled'].includes(copy.state);
    if (first || (!accepted && copy.rev !== row.rev)) {
      Object.assign(row, { at: copy.at, date: copy.date, local_time: copy.local_time, has_text: copy.has_text ? 1 : 0, rev: copy.rev, weekdays: JSON.stringify(copy.weekdays) });
      row.notice_at = this.noticeAt(row, now) ?? copy.until! - LIMITS.repeatWarningMs;
    }
    Object.assign(row, { handed: 1, v: copy.v, state: copy.state, until: copy.until, hide_at: copy.until! + LIMITS.resultHiddenMs, forget_at: copy.until! + LIMITS.resultDeletedMs });
    if (copy.state === 'cancelled') this.finish(row, now);
    if (copy.state === 'unavailable' && before !== 'unavailable' && before !== 'awaiting_approval' && now < copy.until!) core.addNotice('will_not_ring', row.person, row.id);
    this.save(row);
    if (copy.state !== before && !first) this.show(row);
  }

  /** The result is hidden 2 hours after the first ending and deleted at 24 (D15). What changes later does not bring it back. */
  private finish(row: OutgoingRow, now: number): void {
    const end = row.state === 'unavailable' ? Math.max(now, row.at) : now;
    row.hide_at = end + LIMITS.resultHiddenMs;
    row.forget_at = end + LIMITS.resultDeletedMs;
  }

  /** Not at once: an alarm just set needs a moment to arrive. */
  private noticeAt(row: OutgoingRow, now: number): number | null {
    const at = Math.max(noticeTime(row.at, this.core.person().zone), now + 2 * 60_000);
    return at < row.at ? at : null;
  }

  private save(row: OutgoingRow): void {
    this.core.put('outgoing', row);
  }

  private show(row: OutgoingRow): void {
    if (!this.visible(row)) return;
    this.core.ports.live.send({ type: 'outgoing', alarm: viewOf(row) });
    if ((PUSHED_STATES as readonly string[]).includes(row.state)) {
      this.core.tellPhones({ type: 'status', alarm: row.id, state: row.state }, this.core.now + LIMITS.resultHiddenMs);
    }
  }

  async update(id: string, o: Omit<PeerCalls['update_alarm']['in'], 'id' | 'terms' | 'weekdays'> & { weekdays?: number[] | null }): Promise<Outgoing> {
    const { core } = this;
    const row = this.own(id);
    if (o.weekdays === null ? row.weekdays !== null : o.weekdays !== undefined && row.weekdays === null) throw new ApiError('bad_request');
    const { weekdays, ...rest } = o;
    if (!row.handed || core.row('SELECT 1 AS found FROM outbox WHERE person = ?', row.person)) throw new ApiError('try_again', { retryMs: 5000 });
    let answer: PeerCalls['update_alarm']['out'];
    try {
      answer = await core.ports.call(row.person, { type: 'update_alarm', from: core.id, data: { id, terms: this.terms(row.person), ...rest, ...(weekdays && { weekdays }) } });
    } catch (error) {
      logFailure('delivery', error);
      throw new ApiError('try_again', { retryMs: 5000 });
    }
    core.person();
    if (answer.copy) core.change(() => this.follow(id, answer.copy!));
    const current = this.find(id);
    if (!answer.ok) throw new ApiError(answer.reason, answer.reason === 'conflict' && current ? { extra: { alarm: viewOf(current) } } : {});
    if (!current) throw new ApiError('not_found');
    return viewOf(current);
  }

  async cancel(id: string): Promise<Outgoing> {
    const { core } = this;
    this.own(id);
    // A cancellation that overtakes its creation finds nothing to cancel, and then the alarm rings.
    await this.creating.get(id)?.catch(() => {});
    core.person();
    const row = this.own(id);
    if (row.state === 'cancelled' || row.state === 'cancel_pending') return viewOf(row);
    if (!this.mayCancel(row)) throw new ApiError('finished');
    const reply = await this.ask(row.person, 'cancel_alarm', { id }, core.now + 60 * 86_400_000);
    core.person();
    core.change(() => {
      const current = this.find(id);
      if (!current) return;
      if (reply?.answer.copy) this.follow(id, reply.answer.copy);
      else if (reply || this.mayCancel(current)) {
        // Without an answer it can still ring. If the receiver never had it, it cannot.
        current.state = reply ? 'not_delivered' : 'cancel_pending';
        if (reply) this.finish(current, core.now);
        this.save(current);
        this.show(current);
      }
    });
    if (reply && !reply.answer.ok && reply.answer.copy) throw new ApiError('finished');
    return viewOf(this.own(id));
  }

  /** The receiver knows better until when. Here, only what is certainly over (D46). */
  private mayCancel(row: OutgoingRow): boolean {
    return row.weekdays ? row.state !== 'cancelled' && row.state !== 'not_delivered' : !isFinished(row.state) || MAY_RING_AGAIN.includes(row.state);
  }

  /** Answer to a message that had waited in the queue. `byThem`: the permission did not allow it; otherwise they never had it. */
  refused(id: string, byThem: boolean): void {
    const row = this.find(id);
    if (!row || (isFinished(row.state) && !this.mayCancel(row))) return;
    row.state = byThem ? 'unavailable' : 'not_delivered';
    this.finish(row, this.core.now);
    this.save(row);
    this.show(row);
  }

  /** The account of the receiver no longer exists. */
  personGone(person: string): void {
    for (const row of this.core.rows<OutgoingRow>('SELECT * FROM outgoing WHERE person = ?', person)) {
      if (isFinished(row.state) && !row.weekdays) this.core.run('DELETE FROM outgoing WHERE id = ?', row.id);
      else this.follow(row.id, { rev: row.rev, v: row.v + 1, state: 'unavailable', at: row.at, date: row.date, local_time: row.local_time, has_text: false, weekdays: row.weekdays === null ? null : (JSON.parse(row.weekdays) as number[]), until: row.until });
    }
  }

  tick(): void {
    const { core } = this;
    const now = core.now;
    for (const row of core.rows<OutgoingRow>('SELECT * FROM outgoing')) {
      if (row.forget_at !== null && now >= row.forget_at) {
        core.run('DELETE FROM outgoing WHERE id = ?', row.id);
        continue;
      }
      if (row.notice_at !== null && now >= row.notice_at) {
        const warning = row.until === null ? null : row.until - LIMITS.repeatWarningMs;
        const ending = warning !== null && now >= warning;
        row.notice_at = ending ? null : warning;
        this.save(row);
        const kind = ending ? (row.state === 'stored' ? 'repeat_ending' : undefined) : { unavailable: 'will_not_ring', sent: 'not_stored_yet', awaiting_approval: 'still_waiting' }[row.state as string];
        if (kind) core.addNotice(kind, row.person, row.id);
      }
      // The object of the receiver does not answer: say so here, because nobody else will.
      const alone = this.alone(row);
      if (alone && now >= alone.at) {
        row.state = alone.state;
        // It may be there without this side knowing. Before saying that it will not ring, it has to be true.
        if (row.state === 'cancel_pending') core.post(row.person, 'cancel_alarm', { id: row.id }, now + 60 * 86_400_000);
        if (isFinished(row.state)) this.finish(row, now);
        this.save(row);
        this.show(row);
      }
    }
    core.run('DELETE FROM requests WHERE created_at <= ?', now - 86_400_000);
  }

  private alone(row: OutgoingRow): { at: number; state: AlarmState } | null {
    if (row.handed || isFinished(row.state)) return null;
    if (row.state === 'sent') return { at: row.created_at + LIMITS.silenceMs, state: 'late' };
    const end = row.created_at + LIMITS.startWindowMs;
    if (row.weekdays && row.state === 'cancel_pending') return { at: row.until!, state: 'not_delivered' };
    // By then the receiver refuses "wake now" by itself. One for later has to be cancelled there.
    if (row.kind === 'now') return { at: end, state: 'not_delivered' };
    if (row.state === 'late') return { at: end, state: 'cancel_pending' };
    // The zone of the receiver is not known here: the last place where that hour arrives.
    return { at: Date.parse(`${row.date}T${row.local_time}:00Z`) + 12 * 3_600_000 + LIMITS.startWindowMs, state: 'unconfirmed' };
  }

  nextWake(): (number | null)[] {
    const requests = this.core.rows<{ created_at: number }>('SELECT created_at FROM requests').map((r) => r.created_at + 86_400_000);
    return [...requests, ...this.core.rows<OutgoingRow>('SELECT * FROM outgoing').flatMap((r) => [r.forget_at, r.notice_at, this.alone(r)?.at ?? null])];
  }
}
