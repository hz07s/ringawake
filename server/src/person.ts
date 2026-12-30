/** One person: account, sessions, and the door to everything that belongs to them. The same in Cloudflare and in Node. */
import * as c from '@wake/contract';
import { LIMITS, matchRoute } from '@wake/contract';
import type { Notice, Push, RouteName, Snapshot } from '@wake/contract';
import { approvalMessage, importApprovalKey, parseApproval, verifyApproval } from './approval.ts';
import { Core, DAY_NUMBER, SAFETY_MS, TABLES } from './core.ts';
import type { AlarmCopy, DeviceRow, PeerCall, PeerCalls, PeerMessage, Ports, QueuedPush } from './core.ts';
import { ApiError, errorResponse, json, logFailure } from './errors.ts';
import { Linking, pauseView } from './linking.ts';
import type { Caller } from './linking.ts';
import { Receiving } from './receiving.ts';
import { NO_COOKIE, WEB_SESSION, parseBody, readBody, readSession, sessionCookie } from './requests.ts';
import { clean } from './rules.ts';
import { fingerprint, randomText, sameText } from './secrets.ts';
import type { Session } from './secrets.ts';
import { Sending } from './sending.ts';
import { readSecret } from './ticket.ts';
import { dateExists, zoneExists } from './time.ts';

/** A session opened by the entrance, which is who makes the token. Here only its hash is stored. */
export interface NewSession {
  device: string;
  secretHash: string;
  kind: 'android' | 'web';
  label: string;
  zone: string;
  approval_key: string | null;
  push: Push | null;
}

const HOUR = 3_600_000;
const DAY = 86_400_000;
const RETRIES_MS = [5_000, 15_000, 60_000, 300_000, 1_800_000, 6 * HOUR];

/**
 * They go on past the limit of rows of the day (D48): what the phone says, and everything that allows less or only reads. Repeating
 * them does not write without end, except for the events. The rest also passes with fingerprint or PIN.
 */
const ALWAYS: ReadonlySet<RouteName> = new Set([
  'sync', 'live', 'listDevices', 'seeCard', 'pushEvents', 'updateDevice', 'startApproval', 'deleteMe', 'closeDevice', 'cancelInvite', 'readNotice',
  'putGrant', 'revokeGrant', 'pausePerson', 'pauseAll', 'cutAll', 'blockPerson', 'removeLink', 'cancelAlarm', 'declineAlarm', 'skipAlarm',
]);

interface Request_ {
  caller: Caller;
  session: Session;
  params: Record<string, string>;
  search: URLSearchParams;
  body: Uint8Array;
}
type Handler = (r: Request_) => unknown;

export class Person {
  private readonly core: Core;
  private readonly receiving: Receiving;
  private readonly sending: Sending;
  private readonly linking: Linking;
  private delivering: Promise<void> | null = null;
  private again = false;

  constructor(ports: Ports) {
    this.core = new Core(ports);
    this.receiving = new Receiving(this.core);
    this.sending = new Sending(this.core);
    this.linking = new Linking(this.core, this.receiving);
  }

  exists(): boolean {
    return this.core.exists();
  }

  // ---------- From the entrance ----------

  async create(name: string, session: NewSession): Promise<void> {
    const { core } = this;
    if (core.exists()) throw new ApiError('conflict');
    await this.checkSession(session);
    core.open();
    core.change(() => {
      core.put('person', {
        one: 1, name: clean(name), zone: session.zone, created_at: core.now, seq: 0, ringer: null, now_total: LIMITS.nowTotalPerDay, paused_until: 0, code_fails: '[]', repeat_changes: 'later',
        phone_seq: 0, phone_since: 0, phone_push_at: null, wrote_day: 0, wrote: 0,
      });
      this.addDevice(session);
    });
    this.settle();
  }

  /** Someone approved it from a phone of this account. */
  async openSession(session: NewSession): Promise<void> {
    await this.checkSession(session);
    this.core.person();
    this.core.change(() => {
      this.addDevice(session);
      // A new phone could belong to whoever stole the account: it can wake nobody until each friend says yes (S38).
      if (session.kind === 'android') for (const link of this.linking.list()) this.core.post(link.person, 'suspend', {});
    });
    this.settle();
  }

  private async checkSession(session: NewSession): Promise<void> {
    if (!zoneExists(session.zone) || (session.approval_key !== null && !(await importApprovalKey(session.approval_key)))) throw new ApiError('bad_request');
  }

  private addDevice(s: NewSession): void {
    const { core } = this;
    const { now } = core;
    core.put('devices', {
      id: s.device, kind: s.kind, label: clean(s.label), secret: s.secretHash, approval_key: s.approval_key, key_from: now, push: s.push && JSON.stringify(s.push), ready: 1,
      created_at: now, used_at: now, seen_day: DAY_NUMBER(now), applied: 0,
    } satisfies DeviceRow);
    core.touch();
    if (s.kind !== 'android') return;
    // Only one phone rings: the last one that signed in.
    const old = core.ringer();
    core.run('UPDATE person SET ringer = ?, zone = ?', s.device, s.zone);
    if (old) core.postPush(old, { type: 'sync' }, true, now + 7 * DAY);
    this.receiving.zoneChanged();
    this.receiving.phoneChanged(s.device);
  }

  // ---------- Requests ----------

  async handle(request: Request): Promise<Response> {
    let response: Response;
    try {
      const url = new URL(request.url);
      const match = matchRoute(request.method, url.pathname);
      const session = readSession(request);
      if (!match || match.route.auth === 'none') throw new ApiError('not_found');
      if (!session || !this.core.exists()) throw new ApiError('unauthorized');
      const device = await this.enter(session);
      if (match.route.auth === 'android' && device.kind !== 'android') throw new ApiError('phone_only');
      const body = await readBody(request);
      const rings = () => this.core.person().ringer === device.id;
      const header = request.headers.get('x-approval');
      const approved = header !== null && (await this.approve(header, device, request.method, url.pathname, body));
      // Reading and checking take time: the session may have been closed or the account deleted meanwhile.
      if (!this.core.exists() || !this.core.device(device.id)) throw new ApiError('unauthorized');
      const caller: Caller = { device: device.id, kind: device.kind, approved, rings: rings() };
      if (match.route.approval === 'always' && !this.mayPass(match.name, caller)) throw new ApiError(caller.kind === 'web' ? 'phone_only' : 'approval_required');
      if (!approved && !ALWAYS.has(match.name) && this.core.spent()) throw new ApiError('rate_limited', { retryMs: DAY - (this.core.now % DAY) });
      const answer = await this.handlers[match.name as keyof typeof this.handlers]({ caller, session, params: match.params, search: url.searchParams, body });
      response = answer instanceof Response ? answer : json(answer ?? { ok: true });
      if (session.cookie && match.name === 'sync') response.headers.append('set-cookie', sessionCookie(session, this.webLife().idle));
    } catch (error) {
      response = errorResponse(error);
    }
    this.settle();
    return response;
  }

  /**
   * An account without a phone has nobody who could approve, and nobody can wake it (D63): there the web session is enough. But whoever stole one could
   * close the phone first, so after that it has to wait as long as a new key.
   */
  private mayPass(name: RouteName, caller: Caller): boolean {
    if (caller.approved) return true;
    const { ringer, phone_since: closed } = this.core.person();
    return (name === 'approveLogin' || name === 'deleteMe' || name === 'unblockPerson') && ringer === null && (closed === 0 || this.core.now >= closed + LIMITS.newKeyWaitMs);
  }

  private webLife(): { idle: number; total: number } {
    return this.core.person().ringer ? WEB_SESSION.withPhone : WEB_SESSION.alone;
  }

  /** Also without a request of theirs: an open channel would go on listening forever. */
  private closeExpired(): void {
    const { core } = this;
    const { now } = core;
    const life = this.webLife();
    const over = core.rows<DeviceRow>(`SELECT * FROM devices WHERE kind = 'web'`).filter((d) => now >= d.used_at + life.idle || now >= d.created_at + life.total);
    if (over.length === 0) return;
    core.change(() => { for (const { id } of over) core.run('DELETE FROM devices WHERE id = ?', id); });
    for (const { id } of over) core.ports.live.close(id);
  }

  private async enter(session: Session): Promise<DeviceRow> {
    const { core } = this;
    const hash = await fingerprint(session.secret);
    core.person();
    this.closeExpired();
    const device = core.device(session.device);
    if (!device || !sameText(device.secret, hash)) throw new ApiError('unauthorized');
    const { now } = core;
    if (device.kind === 'web') {
      if (now >= device.used_at + HOUR) core.change(() => core.run('UPDATE devices SET used_at = ? WHERE id = ?', now, device.id));
    } else if (device.seen_day !== DAY_NUMBER(now)) {
      core.change(() => core.run('UPDATE devices SET seen_day = ? WHERE id = ?', DAY_NUMBER(now), device.id));
    }
    return device;
  }

  /** The challenge serves once, whatever happens next. */
  private async approve(header: string, device: DeviceRow, method: string, path: string, body: Uint8Array): Promise<true> {
    const { core } = this;
    const proof = parseApproval(header);
    const known = proof && core.row<{ device: string; expires_at: number }>('SELECT * FROM challenges WHERE nonce = ?', proof.nonce);
    if (!proof || known?.device !== device.id) throw new ApiError('approval_invalid');
    core.change(() => core.run('DELETE FROM challenges WHERE nonce = ?', proof.nonce));
    const usable = core.now < known.expires_at && device.approval_key !== null && core.now >= device.key_from;
    const message = await approvalMessage({ method, path, person: core.id, device: device.id, nonce: proof.nonce, body });
    if (!usable || !(await verifyApproval(device.approval_key!, message, proof.signature))) throw new ApiError('approval_invalid');
    return true;
  }

  private readonly handlers = {
    seeLogin: async ({ body }) => {
      const { ticket } = await this.login(parseBody(c.LoginCode, body).code);
      return { kind: ticket.device, label: ticket.label, expires_at: ticket.expires_at };
    },
    approveLogin: async ({ body }) => {
      const { port } = await this.login(parseBody(c.LoginCode, body).code);
      if (!(await port.approve(this.core.id))) throw new ApiError('invalid_code');
    },

    sync: ({ caller, search }) => {
      const applied = Number(search.get('applied') ?? NaN);
      if (caller.kind === 'android' && Number.isSafeInteger(applied)) this.core.change(() => this.receiving.applied(caller.device, applied));
      return this.snapshot(caller.device);
    },
    live: () => {
      throw new ApiError('bad_request');
    },
    updateMe: ({ caller, body }) => {
      const o = parseBody(c.UpdateMe, body);
      if ((o.zone !== undefined && !zoneExists(o.zone)) || (o.name !== undefined && clean(o.name) === '')) throw new ApiError('bad_request');
      const { ringer, now_total: total, repeat_changes: told } = this.core.person();
      if (o.zone !== undefined && ringer && !caller.rings) throw new ApiError('phone_only');
      const widens = (o.now_total_per_day !== undefined && o.now_total_per_day > total) || (o.repeat_changes === 'at_once' && told !== 'at_once');
      if (widens && !(caller.approved && caller.rings)) throw new ApiError(caller.rings ? 'approval_required' : 'phone_only');
      this.core.change(() => {
        const row = this.core.person();
        this.core.run('UPDATE person SET name = ?, zone = ?, now_total = ?, repeat_changes = ?',
          o.name === undefined ? row.name : clean(o.name), o.zone ?? row.zone, o.now_total_per_day ?? row.now_total, o.repeat_changes ?? row.repeat_changes);
        this.core.touch();
        if (o.zone !== undefined && o.zone !== row.zone) this.zoneChanged(caller.rings);
      });
    },
    deleteMe: () => {
      this.deleteEverything();
      return json({ ok: true }, 200, { 'set-cookie': NO_COOKIE });
    },
    listDevices: ({ caller }) => {
      const { ringer } = this.core.person();
      return {
        devices: this.core.rows<DeviceRow>('SELECT * FROM devices').map((d) => ({
          device: d.id, kind: d.kind, label: d.label, created_at: d.created_at, this_one: d.id === caller.device, rings: d.id === ringer,
        })),
      };
    },
    updateDevice: ({ caller, body }) => {
      const o = parseBody(c.UpdateDevice, body);
      if (o.zone !== undefined && !zoneExists(o.zone)) throw new ApiError('bad_request');
      this.core.change(() => {
        const row = this.core.device(caller.device)!;
        const push = o.push === undefined ? row.push : o.push && JSON.stringify(o.push);
        const ready = o.ready === undefined ? row.ready : Number(o.ready);
        // The same address in another device of mine is an old session of this very phone.
        if (push !== null && push !== row.push) this.core.run('UPDATE devices SET push = NULL WHERE push = ?', push);
        if (push !== row.push || ready !== row.ready) this.core.run('UPDATE devices SET push = ?, ready = ? WHERE id = ?', push, ready, caller.device);
        if (push !== null && push !== row.push && caller.rings) this.receiving.addressChanged(caller.device);
        const { zone } = this.core.person();
        if (!caller.rings || o.zone === undefined || o.zone === zone) return;
        this.core.run('UPDATE person SET zone = ?', o.zone);
        this.core.touch();
        this.zoneChanged(true);
      });
    },
    replaceKey: async ({ caller, body }) => {
      const { approval_key: key } = parseBody(c.ReplaceKey, body);
      if (!(await importApprovalKey(key))) throw new ApiError('bad_request');
      const row = this.core.device(caller.device);
      if (!row) throw new ApiError('unauthorized');
      // Whoever only stole the session could bring their own key: it has to wait, and in the meantime nothing can be widened.
      const from = row.approval_key === null ? this.core.now : this.core.now + LIMITS.newKeyWaitMs;
      this.core.change(() => this.core.run('UPDATE devices SET approval_key = ?, key_from = ? WHERE id = ?', key, from, caller.device));
      return { works_from: from };
    },
    closeDevice: ({ caller, params }) => {
      const device = this.core.device(params.device!);
      if (!device) throw new ApiError('not_found');
      this.closeDevice(device, caller.device === device.id);
      return caller.device === device.id && device.kind === 'web' ? json({ ok: true }, 200, { 'set-cookie': NO_COOKIE }) : undefined;
    },
    startApproval: ({ caller }) => {
      // The one that is still good for a while: asking over and over does not write.
      const same = this.core.row<{ nonce: string; expires_at: number }>('SELECT * FROM challenges WHERE device = ? AND expires_at > ?', caller.device, this.core.now + LIMITS.approvalMs / 2);
      if (same) return { nonce: same.nonce, expires_at: same.expires_at };
      const nonce = randomText(16);
      const expires = this.core.now + LIMITS.approvalMs;
      this.core.change(() => {
        this.core.run('DELETE FROM challenges WHERE device = ?', caller.device);
        this.core.put('challenges', { nonce, device: caller.device, expires_at: expires });
      });
      return { nonce, expires_at: expires };
    },

    createInvite: () => this.linking.createInvite(),
    seeInvite: ({ body }) => this.linking.seeInvite(parseBody(c.InviteSecret, body).secret),
    acceptInvite: async ({ caller, body }) => {
      const { secret, grant } = parseBody(c.AcceptInvite, body);
      return { link: await this.linking.acceptInvite(secret, grant, caller) };
    },
    renewInvite: async ({ params }) => ({ qr: await this.linking.renewQr(params.invite!) }),
    cancelInvite: ({ params }) => this.linking.cancelInvite(params.invite!),

    confirmLink: ({ caller, params, body }) => {
      const { match, grant } = parseBody(c.ConfirmLink, body);
      return { link: this.linking.confirm(params.person!, match, grant, caller) };
    },
    removeLink: ({ caller, params }) => this.linking.remove(params.person!, caller),
    seeCard: async ({ params }) => {
      const terms = this.linking.terms(params.person!);
      const card = await this.core.ports.call(params.person!, { type: 'card', from: this.core.id, data: {} });
      return { ready: terms !== null && card.ready, now_left: Math.max(0, (terms?.wake_now ? terms.now_per_day : 0) - card.now_used) };
    },
    trustPerson: ({ caller, params }) => ({ link: this.linking.trust(params.person!, caller) }),
    blockPerson: ({ caller, params }) => this.linking.block(params.person!, caller),
    unblockPerson: ({ caller, params }) => this.linking.unblock(params.person!, caller),

    putGrant: ({ caller, params, body }) => ({ link: this.linking.putGrant(params.person!, parseBody(c.GrantSettings, body), caller) }),
    revokeGrant: ({ caller, params }) => this.linking.revoke(params.person!, caller),
    renewGrant: ({ caller, params }) => ({ link: this.linking.renew(params.person!, caller) }),
    pausePerson: ({ caller, params, body }) => this.linking.pause(params.person!, parseBody(c.Pause, body).until, caller),
    resumePerson: ({ caller, params }) => this.linking.resume(params.person!, caller),
    pauseAll: ({ caller, body }) => this.linking.pauseAll(parseBody(c.Pause, body).until, caller),
    resumeAll: ({ caller }) => this.linking.resumeAll(caller),
    cutAll: ({ caller }) => {
      this.linking.pauseAll(null, caller);
      for (const device of this.core.rows<DeviceRow>(`SELECT * FROM devices WHERE kind = 'web'`)) this.closeDevice(device, false);
      return caller.kind === 'web' ? json({ ok: true }, 200, { 'set-cookie': NO_COOKIE }) : undefined;
    },

    createAlarm: ({ caller, body }) => {
      const o = parseBody(c.CreateAlarm, body);
      if (o.kind === 'at' && !dateExists(o.date)) throw new ApiError('bad_request');
      return this.sending.create(o, caller.kind === 'web');
    },
    updateAlarm: async ({ caller, params, body }) => {
      const { base_rev, date, local_time, text, repeat } = parseBody(c.UpdateAlarm, body);
      if (!dateExists(date)) throw new ApiError('bad_request');
      return { alarm: await this.sending.update(params.alarm!, { base_rev, date, local_time, from_web: caller.kind === 'web', ...(text !== undefined && { text }), ...(repeat !== undefined && { weekdays: repeat && repeat.weekdays }) }) };
    },
    cancelAlarm: async ({ params }) => ({ alarm: await this.sending.cancel(params.alarm!) }),
    acceptAlarm: ({ caller, params }) => {
      if (!caller.rings) throw new ApiError('phone_only');
      this.core.change(() => this.receiving.accept(params.alarm!));
    },
    declineAlarm: ({ caller, params }) => this.core.change(() => this.receiving.decline(params.alarm!, caller.rings)),
    skipAlarm: ({ caller, params, body }) => {
      const { date } = parseBody(c.SkipNext, body);
      this.core.change(() => this.receiving.skip(params.alarm!, date, caller));
    },
    pushEvents: ({ caller, body }) => {
      const { events, applied } = parseBody(c.PushEvents, body);
      this.core.change(() => {
        this.receiving.events(caller.device, events);
        if (applied !== undefined) this.receiving.applied(caller.device, applied);
      });
      return { taken: events.map((e) => e.event_id), server_time: this.core.now };
    },
    readNotice: ({ params }) => {
      if (!this.core.row('SELECT 1 AS found FROM notices WHERE id = ?', params.notice!)) throw new ApiError('not_found');
      this.core.change(() => this.core.run('DELETE FROM notices WHERE id = ?', params.notice!));
    },
  } satisfies Record<Exclude<RouteName, 'createPerson' | 'startLogin' | 'claimLogin'>, Handler>;

  /** For the WebSocket: the adapters open it after this check. */
  async mayListen(request: Request): Promise<string> {
    const session = readSession(request);
    if (!session || !this.core.exists()) throw new ApiError('unauthorized');
    const { id } = await this.enter(session);
    this.settle();
    return id;
  }

  private async login(code: string) {
    const secret = readSecret(code);
    if (secret?.kind === 'friend') throw new ApiError('wrong_code_kind');
    const port = secret && this.core.ports.ticket(await this.core.ports.keys.hide('code', secret.key));
    const ticket = await port?.read();
    if (!port || ticket?.kind !== 'login' || ticket.person !== null) throw new ApiError('invalid_code');
    return { port, ticket };
  }

  /** The time of the alarms is the wall clock of whoever receives. */
  private zoneChanged(fromPhone: boolean): void {
    this.receiving.zoneChanged();
    this.receiving.review(fromPhone);
  }

  private closeDevice(device: DeviceRow, itself: boolean): void {
    const { core } = this;
    core.change(() => {
      const rang = core.person().ringer === device.id;
      // Its last message: it will be refused, and then it deletes the alarms of others.
      if (!itself && device.kind === 'android') core.postPush(device, { type: 'sync' }, true, core.now + 7 * DAY);
      core.run('DELETE FROM devices WHERE id = ?', device.id);
      core.run('DELETE FROM challenges WHERE device = ?', device.id);
      core.touch();
      if (!rang) return;
      // From when it has no phone. 0 = the phone left by itself, so nobody took it away.
      core.run('UPDATE person SET ringer = NULL, phone_push_at = NULL, phone_since = ?', itself ? 0 : core.now);
      this.receiving.review(true);
    });
    core.ports.live.close(device.id);
  }

  private snapshot(device: string): Snapshot {
    const { core } = this;
    const row = core.person();
    return {
      server_time: core.now, seq: row.seq,
      me: { person: core.id, name: row.name, zone: row.zone, device, ringer: row.ringer, paused: pauseView(row.paused_until, core.now), now_total_per_day: row.now_total, repeat_changes: row.repeat_changes },
      links: this.linking.list(), blocked: this.linking.blocks(), invites: this.linking.pendingInvites(),
      incoming: this.receiving.incoming(device), outgoing: this.sending.list(),
      notices: core.rows<Omit<Notice, 'notice'> & { id: string }>('SELECT * FROM notices').map(({ id, ...n }) => ({ notice: id, kind: n.kind, person: n.person, alarm: n.alarm, created_at: n.created_at })),
    };
  }

  /** Nothing of this person is left, except the messages that tell the others. They go out and then the object empties itself (S43). */
  private deleteEverything(): void {
    const { core } = this;
    const others = new Set(
      ['SELECT person AS id FROM links', 'SELECT person AS id FROM grants', 'SELECT sender AS id FROM alarms', 'SELECT person AS id FROM outgoing']
        .flatMap((sql) => core.rows<{ id: string }>(sql)).map((r) => r.id).filter((id) => id !== '' && id !== core.id),
    );
    const devices = core.rows<DeviceRow>('SELECT * FROM devices');
    core.change(() => {
      for (const table of TABLES) core.run(`DELETE FROM ${table}`);
      for (const other of others) core.post(other, 'person_gone', {});
      for (const device of devices) if (device.kind === 'android') core.postPush(device, { type: 'sync' }, true, core.now + DAY);
    });
    for (const device of devices) core.ports.live.close(device.id);
  }

  // ---------- From other people's objects ----------

  /** Null for someone who does not exist is the same answer as for a refusal. */
  receive<K extends PeerCall>(message: PeerMessage<K>): PeerCalls[K]['out'] {
    const { type, from } = message;
    if (!this.core.exists()) {
      const nobody: { [T in PeerCall]?: PeerCalls[T]['out'] } = {
        create_alarm: { ok: false, reason: null }, update_alarm: { ok: false, reason: 'unavailable', copy: null }, cancel_alarm: { ok: false, copy: null }, card: { ready: false, now_used: 0 },
      };
      return (nobody[type] ?? null) as PeerCalls[K]['out'];
    }
    this.closeExpired();
    const answer = this.core.change(() => (this.peers[type] as (from: string, data: unknown) => PeerCalls[K]['out'])(from, message.data));
    this.settle();
    return answer;
  }

  private readonly peers: { [K in PeerCall]: (from: string, data: PeerCalls[K]['in']) => PeerCalls[K]['out'] | void } = {
    see_invite: (from, data) => this.linking.peerSeesInvite(from, data),
    claim_invite: (from, data) => this.linking.peerClaims(from, data),
    link_confirmed: (from, { terms }) => this.linking.peerConfirmed(from, terms),
    link_closed: (from, { match }) => this.linking.peerClosed(from, match),
    terms: (from, { terms }) => this.linking.peerTerms(from, terms),
    suspend: (from) => this.linking.peerSuspended(from),
    person_gone: (from) => {
      this.linking.peerGone(from);
      this.sending.personGone(from);
    },
    create_alarm: (from, data) => this.receiving.create(from, data),
    update_alarm: (from, data) => this.receiving.update(from, data),
    cancel_alarm: (from, { id }) => this.receiving.cancel(from, id),
    alarm_status: (_from, { id, copy }) => this.sending.follow(id, copy),
    card: (from) => ({ ready: this.receiving.ready(), now_used: this.receiving.usedToday(from) }),
  };

  private call<K extends PeerCall>(person: string, message: PeerMessage<K>): Promise<PeerCalls[K]['out']> {
    return this.core.ports.call(person, message);
  }

  // ---------- Time and deliveries ----------

  /** What had to happen by now. It can run at any moment and any number of times. */
  async tick(): Promise<void> {
    if (this.core.exists()) {
      this.closeExpired();
      this.core.change(() => {
        this.receiving.tick();
        this.sending.tick();
        this.linking.tick();
      });
    }
    this.settle();
    await this.delivering;
  }

  /** After any change: tell the screens, send what is pending and make sure of waking up in time. */
  private settle(): void {
    this.core.ping();
    this.schedule();
    if (this.delivering) {
      this.again = true;
      return;
    }
    if (!this.pending()) return;
    // One step later: otherwise a message to myself would come back here before `delivering` is set.
    this.delivering = Promise.resolve().then(() => this.deliverAll()).catch((error: unknown) => logFailure('delivery', error)).finally(() => {
      this.delivering = null;
      const { again } = this;
      this.again = false;
      if (again) this.settle();
      else {
        this.core.ping();
        this.schedule();
      }
    });
    this.core.ports.background(this.delivering);
  }

  private opened(): boolean {
    return this.core.row(`SELECT 1 AS found FROM sqlite_master WHERE type = 'table' AND name = 'outbox'`) !== null;
  }

  private pending(): boolean {
    if (!this.opened()) return false;
    const { now } = this.core;
    if (this.core.row('SELECT 1 AS found FROM outbox WHERE next_at <= ?', now)) return true;
    if (!this.core.exists()) return this.core.row('SELECT 1 AS found FROM outbox') === null;
    const { tell, push } = this.receiving.due();
    const { phone_push_at: sync } = this.core.person();
    return tell.length > 0 || push.length > 0 || (sync !== null && sync <= now);
  }

  schedule(): void {
    if (!this.opened()) return;
    const { now } = this.core;
    const outbox = this.core.rows<{ next_at: number }>('SELECT next_at FROM outbox').map((r) => r.next_at);
    const rest = this.core.exists() ? [this.core.person().phone_push_at, ...this.receiving.nextWake(), ...this.sending.nextWake(), ...this.linking.nextWake()] : [];
    const times = [...outbox, ...rest].filter((t) => t !== null);
    // What is due now is being delivered; the wake-up is only the safety net.
    if (times.length > 0) this.core.ports.wakeAt(Math.min(...times.map((t) => (t <= now ? now + SAFETY_MS : t))));
  }

  private async deliverAll(): Promise<void> {
    // Bounded: a failure that repeats waits for the next wake-up instead of turning here forever.
    for (let round = 0; round < 20 && this.pending(); round++) {
      const alive = this.core.exists();
      const { tell, push } = alive ? this.receiving.due() : { tell: [], push: [] };
      await Promise.all([
        this.deliverOutbox(),
        alive ? this.receiving.pushSync() : null,
        ...push.map((row) => this.receiving.pushAlarm(row.id)),
        ...tell.map(async (row) => {
          let ok = true;
          try {
            // Whoever deleted their account no longer waits for anything.
            if (row.sender !== '') await this.call(row.sender, { type: 'alarm_status', from: this.core.id, data: { id: row.id, copy: this.receiving.copy(row) } });
          } catch (error) {
            logFailure('delivery', error);
            ok = false;
          }
          if (this.core.exists()) this.core.change(() => this.receiving.told(row.id, row.v, ok));
        }),
      ]);
      if (!this.opened()) return;
      if (!this.core.exists() && !this.core.row('SELECT 1 AS found FROM outbox')) {
        await this.core.db.destroy();
        return;
      }
    }
  }

  /** In order for each person. If one fails, the following ones for the same person wait. */
  private async deliverOutbox(): Promise<void> {
    const { core } = this;
    interface Row { id: number; person: string | null; message: string; tries: number; next_at: number; expires_at: number }
    const rows = core.rows<Row>('SELECT * FROM outbox ORDER BY id');
    const lanes = Map.groupBy(rows, (r) => r.person ?? `push ${r.id}`);
    await Promise.all([...lanes.values()].map(async (lane) => {
      for (const row of lane) {
        if (row.next_at > core.now) return;
        let done = core.now >= row.expires_at;
        if (!done) {
          try {
            done = row.person === null ? await this.sendQueued(JSON.parse(row.message) as QueuedPush, row.expires_at) : await this.sendMessage(row.person, JSON.parse(row.message) as PeerMessage);
          } catch (error) {
            logFailure('delivery', error);
          }
        }
        if (!this.opened()) return;
        const wait = RETRIES_MS[Math.min(row.tries, RETRIES_MS.length - 1)]!;
        core.change(() => (done ? core.run('DELETE FROM outbox WHERE id = ?', row.id) : core.run('UPDATE outbox SET tries = tries + 1, next_at = ? WHERE id = ?', core.now + wait, row.id)));
        if (!done) return;
      }
    }));
  }

  private async sendQueued({ target, data, urgent }: QueuedPush, expires: number): Promise<boolean> {
    // It waited, and something else is true by now: "it has not arrived" must not appear after "awake".
    if (data.type === 'status' && this.core.exists() && this.sending.stateOf(data.alarm!) !== data.state) return true;
    const result = await this.core.ports.push.send({ target, data: this.core.message(data), ttlMs: expires - this.core.now, urgent });
    return result !== 'retry';
  }

  private async sendMessage(person: string, message: PeerMessage): Promise<boolean> {
    const answer = await this.call(person, message);
    if (!this.core.exists()) return true;
    if (message.type !== 'create_alarm' && message.type !== 'cancel_alarm') return true;
    const { id } = message.data as { id: string };
    const { ok, copy } = answer as { ok: boolean; copy?: AlarmCopy | null };
    this.core.change(() => (copy ? this.sending.follow(id, copy) : this.sending.refused(id, message.type === 'create_alarm' && !ok)));
    return true;
  }

  /** Only for the tests of data retention. */
  get database() {
    return this.core.db;
  }
}
