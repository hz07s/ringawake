import type { AlarmState, LiveMessage, Push, PushMessage, RefusalReason, Terms } from '@wake/contract';
import { ApiError } from './errors.ts';
import { all, first, hasTable, put, run } from './database.ts';
import type { Database, Row } from './database.ts';
import type { PushSender } from './push.ts';
import type { Keys } from './secrets.ts';
import { randomHex } from './secrets.ts';
import type { TicketPort } from './ticket.ts';

/** An alarm on its way to whoever receives it. The text stays there, never with whoever sent it. */
export interface AlarmRequest {
  /** What the sender knows about the permission. The reasons that they may see are computed with this, so they never tell a pause or a revocation. */
  terms: Terms | null;
  id: string;
  group: string | null;
  kind: 'now' | 'at';
  date: string | null;
  local_time: string | null;
  text: string | null;
  asked_at: number;
  /** Only matters for an alarm to oneself. */
  from_web: boolean;
  /** Days of the week, if it repeats. */
  weekdays: number[] | null;
}
/** `until`: end of the repetition. */
export interface AlarmCopy { rev: number; v: number; state: AlarmState; at: number; date: string | null; local_time: string | null; has_text: boolean; weekdays: number[] | null; until: number | null }

/** What one person's object asks of another. Only the server itself can send these. */
export interface PeerCalls {
  see_invite: { in: { invite: string }; out: { name: string; expires_at: number } | null };
  claim_invite: { in: { invite: string; name: string; terms: Terms | null; relink: boolean }; out: { name: string; match: number } | 'already_linked' | 'limit_reached' | null };
  link_confirmed: { in: { terms: Terms | null }; out: null };
  /** `match`: the number of the attempt that ends, so that a message that waited does not end a later one. */
  link_closed: { in: { match: number | null }; out: null };
  terms: { in: { terms: Terms }; out: null };
  suspend: { in: object; out: null };
  person_gone: { in: object; out: null };
  create_alarm: { in: AlarmRequest; out: { ok: true; copy: AlarmCopy } | { ok: false; reason: RefusalReason | null } };
  update_alarm: { in: { id: string; terms: Terms | null; base_rev: number; date: string; local_time: string; text?: string | null; weekdays?: number[]; /** Only matters for an alarm to oneself. */ from_web: boolean }; out: { ok: true; copy: AlarmCopy } | { ok: false; reason: 'conflict' | 'finished' | 'unavailable' | 'needs_acceptance' | RefusalReason; copy: AlarmCopy | null } };
  cancel_alarm: { in: { id: string }; out: { ok: true; copy: AlarmCopy } | { ok: false; copy: AlarmCopy | null } };
  alarm_status: { in: { id: string; copy: AlarmCopy }; out: null };
  card: { in: object; out: { ready: boolean; now_used: number } };
}
export type PeerCall = keyof PeerCalls;
export interface PeerMessage<K extends PeerCall = PeerCall> { type: K; from: string; data: PeerCalls[K]['in'] }

export interface Live {
  send(message: LiveMessage): void;
  close(device: string): void;
}

/** The outside world of a person. Cloudflare and Node each bring their own. */
export interface Ports {
  id: string;
  now(): number;
  db: Database;
  keys: Keys;
  push: PushSender;
  live: Live;
  ticket(name: string): TicketPort;
  call<K extends PeerCall>(person: string, message: PeerMessage<K>): Promise<PeerCalls[K]['out']>;
  /** Asks to be woken with `tick()` at that time, or before. */
  wakeAt(time: number): void;
  /** Instead of ROWS_PER_DAY. Only for the tests: reaching the real one takes minutes. */
  rowsPerDay?: number;
  /** Work that goes on after answering. */
  background(work: Promise<void>): void;
}

const SCHEMA = [
  `CREATE TABLE person (one INTEGER PRIMARY KEY, name TEXT NOT NULL, zone TEXT NOT NULL, created_at INTEGER NOT NULL, seq INTEGER NOT NULL,
    ringer TEXT, now_total INTEGER NOT NULL, paused_until INTEGER NOT NULL, code_fails TEXT NOT NULL,
    phone_seq INTEGER NOT NULL, phone_since INTEGER NOT NULL, phone_push_at INTEGER, wrote_day INTEGER NOT NULL, wrote INTEGER NOT NULL,
    repeat_changes TEXT NOT NULL)`,
  `CREATE TABLE devices (id TEXT PRIMARY KEY, kind TEXT NOT NULL, label TEXT NOT NULL, secret TEXT NOT NULL, approval_key TEXT, key_from INTEGER NOT NULL,
    push TEXT, ready INTEGER NOT NULL, created_at INTEGER NOT NULL, used_at INTEGER NOT NULL, seen_day INTEGER NOT NULL, applied INTEGER NOT NULL) WITHOUT ROWID`,
  `CREATE TABLE challenges (nonce TEXT PRIMARY KEY, device TEXT NOT NULL, expires_at INTEGER NOT NULL) WITHOUT ROWID`,
  `CREATE TABLE invites (id TEXT PRIMARY KEY, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, state TEXT NOT NULL) WITHOUT ROWID`,
  `CREATE TABLE links (person TEXT PRIMARY KEY, name TEXT NOT NULL, state TEXT NOT NULL, since INTEGER NOT NULL, match INTEGER, options TEXT, terms TEXT) WITHOUT ROWID`,
  `CREATE TABLE grants (person TEXT PRIMARY KEY, settings TEXT NOT NULL, granted_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, paused_until INTEGER NOT NULL,
    suspended INTEGER NOT NULL, warned INTEGER NOT NULL, seq INTEGER NOT NULL) WITHOUT ROWID`,
  `CREATE TABLE blocks (person TEXT PRIMARY KEY, name TEXT NOT NULL, since INTEGER NOT NULL) WITHOUT ROWID`,
  // The events live inside their alarm: one written row for each group that arrives.
  `CREATE TABLE alarms (id TEXT PRIMARY KEY, sender TEXT NOT NULL, kind TEXT NOT NULL, rev INTEGER NOT NULL, date TEXT, local_time TEXT, at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL, status TEXT NOT NULL, accepted INTEGER NOT NULL, has_text INTEGER NOT NULL, text TEXT, phone TEXT NOT NULL, created_at INTEGER NOT NULL,
    events TEXT NOT NULL, state TEXT NOT NULL, v INTEGER NOT NULL, changed_at INTEGER NOT NULL, next_at INTEGER, sent_at INTEGER NOT NULL, push_at INTEGER,
    tell_at INTEGER, seq INTEGER NOT NULL, weekdays TEXT, skip TEXT, hold_at INTEGER) WITHOUT ROWID`,
  // Cancelled before they arrived, for a day: a creation that was still on its way must not ring (S39).
  `CREATE TABLE never (id TEXT PRIMARY KEY, at INTEGER NOT NULL) WITHOUT ROWID`,
  `CREATE TABLE outgoing (id TEXT PRIMARY KEY, person TEXT NOT NULL, group_id TEXT, kind TEXT NOT NULL, rev INTEGER NOT NULL, date TEXT, local_time TEXT, at INTEGER NOT NULL,
    has_text INTEGER NOT NULL, state TEXT NOT NULL, v INTEGER NOT NULL, handed INTEGER NOT NULL, created_at INTEGER NOT NULL, hide_at INTEGER, forget_at INTEGER, notice_at INTEGER,
    weekdays TEXT, until INTEGER) WITHOUT ROWID`,
  `CREATE TABLE requests (id TEXT PRIMARY KEY, body TEXT NOT NULL, answer TEXT, created_at INTEGER NOT NULL) WITHOUT ROWID`,
  // Rowid: it keeps the order in which they must arrive.
  `CREATE TABLE outbox (id INTEGER PRIMARY KEY, person TEXT, message TEXT NOT NULL, tries INTEGER NOT NULL, next_at INTEGER NOT NULL, expires_at INTEGER NOT NULL)`,
  `CREATE TABLE notices (id TEXT PRIMARY KEY, kind TEXT NOT NULL, person TEXT NOT NULL, alarm TEXT, created_at INTEGER NOT NULL) WITHOUT ROWID`,
];
export const TABLES = ['person', 'devices', 'challenges', 'invites', 'links', 'grants', 'blocks', 'alarms', 'never', 'outgoing', 'requests', 'outbox', 'notices'] as const;

export interface PersonRow {
  one: number; name: string; zone: string; created_at: number; seq: number; ringer: string | null; now_total: number; paused_until: number; code_fails: string;
  phone_seq: number; phone_since: number; phone_push_at: number | null;
  /** Rows written by this account on that UTC day (D48). */
  wrote_day: number; wrote: number;
  /** When whoever set one that repeats is told of a change (D57). */
  repeat_changes: 'later' | 'at_once';
}
export interface DeviceRow {
  id: string; kind: 'android' | 'web'; label: string; secret: string; approval_key: string | null; key_from: number; push: string | null; ready: number;
  created_at: number; used_at: number; seen_day: number; applied: number;
}
/** A push waiting in the outbox: to a device that may already be closed, so it carries the address. */
export interface QueuedPush { target: Push; data: Record<string, string>; urgent: boolean }

/** Something not delivered yet is tried again at the latest in this time, even if the object dies in the middle. */
export const SAFETY_MS = 60_000;
/**
 * Rows that one account can write in a day before what is not essential has to wait (D48). A normal day, with 2 alarms, is
 * about 50. A very heavy one, measured in cost.test.ts, is 1,332: 20 friends woken together 5 times, each with two second checks.
 * It is 3 % of the free plan: about 33 accounts would have to abuse it at once to use it up.
 */
export const ROWS_PER_DAY = 3000;
export const DAY_NUMBER = (now: number): number => Math.floor(now / 86_400_000);

/** Database and outbox of one person, shared by the parts of `Person`. */
export class Core {
  readonly ports: Ports;
  private touched = false;
  private pinged = false;
  private counted: { day: number; before: number; mark: number } | null = null;

  constructor(ports: Ports) {
    this.ports = ports;
  }

  get db(): Database {
    return this.ports.db;
  }
  get id(): string {
    return this.ports.id;
  }
  get now(): number {
    return this.ports.now();
  }

  exists(): boolean {
    return hasTable(this.db, 'person') && this.find() !== null;
  }
  open(): void {
    if (!hasTable(this.db, 'person')) for (const statement of SCHEMA) run(this.db, statement);
  }

  rows<T>(sql: string, ...params: (string | number | null)[]): T[] {
    return all(this.db, sql, ...params) as unknown as T[];
  }
  row<T>(sql: string, ...params: (string | number | null)[]): T | null {
    return (first(this.db, sql, ...params) as T | undefined) ?? null;
  }
  run(sql: string, ...params: (string | number | null)[]): void {
    run(this.db, sql, ...params);
  }
  put(table: (typeof TABLES)[number], row: object): void {
    put(this.db, table, row as Row);
  }

  private find(): PersonRow | null {
    return this.row<PersonRow>('SELECT * FROM person');
  }
  /** Throws if the account was deleted while waiting for something. */
  person(): PersonRow {
    const row = hasTable(this.db, 'person') ? this.find() : null;
    if (!row) throw new ApiError('unauthorized');
    return row;
  }

  /**
   * One change, all or nothing. If `work` calls `touch()`, the sequence number goes up once and the open screens are told.
   * Everything decided about permissions happens inside, so a revocation cannot slip into the middle.
   */
  change<T>(work: () => T): T {
    this.touched = false;
    const result = this.db.transaction(work);
    if (this.touched) this.pinged = true;
    this.touched = false;
    return result;
  }

  /**
   * Rows written today. It is kept in the same row that almost every change writes anyway, so counting costs nothing; if the
   * object sleeps, only the last few since then are lost.
   */
  wroteToday(): number {
    const day = DAY_NUMBER(this.now);
    const { written } = this.db;
    if (!this.counted) {
      const { wrote_day, wrote } = this.person();
      this.counted = { day: wrote_day, before: wrote, mark: written };
    }
    if (this.counted.day !== day) this.counted = { day, before: 0, mark: written };
    return this.counted.before + written - this.counted.mark;
  }
  spent(): boolean {
    return this.wroteToday() >= (this.ports.rowsPerDay ?? ROWS_PER_DAY);
  }

  /** The number that this change will have. */
  touch(): number {
    if (!this.touched) {
      this.run('UPDATE person SET seq = seq + 1, wrote_day = ?, wrote = ?', DAY_NUMBER(this.now), this.wroteToday());
      this.touched = true;
    }
    return this.person().seq;
  }

  /** The phone that rings must apply this change: it is told until it says that it has. */
  touchPhone(fromPhone: boolean): number {
    const seq = this.touch();
    // The phone that made the change has already applied it. It is only reminded if in a while it does not say so.
    const since = this.now + (fromPhone ? SAFETY_MS : 0);
    if (this.person().ringer) this.run('UPDATE person SET phone_seq = ?, phone_since = ?, phone_push_at = ?', seq, since, since);
    return seq;
  }

  /** After the changes of one request. */
  ping(): void {
    if (!this.pinged) return;
    this.pinged = false;
    const row = hasTable(this.db, 'person') ? this.find() : null;
    if (row) this.ports.live.send({ type: 'sync', seq: row.seq });
  }

  device(id: string | null): DeviceRow | null {
    return id === null ? null : this.row<DeviceRow>('SELECT * FROM devices WHERE id = ?', id);
  }
  ringer(): DeviceRow | null {
    return this.device(this.person().ringer);
  }

  post<K extends PeerCall>(person: string, type: K, data: PeerCalls[K]['in'], expires = this.now + 30 * 86_400_000): void {
    // After a long failure the oldest one could wait for hours, and everything behind it. Something new is a good moment to try again.
    this.run('UPDATE outbox SET next_at = ? WHERE person = ? AND next_at > ?', this.now, person, this.now);
    this.run('INSERT INTO outbox (person, message, tries, next_at, expires_at) VALUES (?, ?, 0, ?, ?)', person, JSON.stringify({ type, from: this.id, data }), this.now, expires);
  }
  postPush(device: DeviceRow, data: Record<string, string>, urgent: boolean, expires: number): void {
    if (!device.push) return;
    const queued: QueuedPush = { target: JSON.parse(device.push) as Push, data, urgent };
    this.run('INSERT INTO outbox (person, message, tries, next_at, expires_at) VALUES (NULL, ?, 0, ?, ?)', JSON.stringify(queued), this.now, expires);
  }
  /** Android phones of this person, for what is told to whoever sets alarms. */
  tellPhones(data: Record<string, string>, expires: number): void {
    for (const device of this.rows<DeviceRow>(`SELECT * FROM devices WHERE kind = 'android'`)) this.postPush(device, data, true, expires);
  }

  addNotice(kind: string, person: string, alarm: string | null): void {
    const id = randomHex(8);
    this.run('INSERT INTO notices (id, kind, person, alarm, created_at) VALUES (?, ?, ?, ?, ?)', id, kind, person, alarm, this.now);
    this.touch();
    this.tellPhones({ type: 'notice', notice: id, kind, person }, this.now + 12 * 3_600_000);
  }

  /** Complete message: the common fields are added when it is sent, because the time must be that of sending. */
  message(data: Record<string, string>): PushMessage {
    const seq = hasTable(this.db, 'person') ? (this.find()?.seq ?? 0) : 0;
    return { v: '1', seq: String(seq), server_time: String(this.now), ...data } as unknown as PushMessage;
  }
}
