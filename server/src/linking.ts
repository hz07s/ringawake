/** Invitations, links, permissions, pauses and blocks. */
import { LIMITS } from '@wake/contract';
import type { Grant, GrantSettings, Link, Snapshot, Terms } from '@wake/contract';
import type { Core, PeerCalls } from './core.ts';
import { ApiError } from './errors.ts';
import { reserveTry, returnTry } from './gate.ts';
import { FOREVER, LASTS_MS, termsOf, widens } from './permission.ts';
import type { GrantRow, Receiving } from './receiving.ts';
import { randomHex } from './secrets.ts';
import { newCode, newFriendSecret, readSecret } from './ticket.ts';

interface LinkRow { person: string; name: string; state: 'confirm_here' | 'waiting_other' | 'active'; since: number; match: number | null; options: string | null; terms: string | null }
interface InviteRow { id: string; created_at: number; expires_at: number; state: 'open' | 'used' | 'cancelled' }

/** Who asks, already verified. */
export interface Caller {
  device: string;
  kind: 'android' | 'web';
  /** With fingerprint or PIN. */
  approved: boolean;
  /** It is the phone that rings: it has already applied its own restrictions (S4). */
  rings: boolean;
}

const HOUR = 3_600_000;

export class Linking {
  private readonly core: Core;
  private readonly receiving: Receiving;
  constructor(core: Core, receiving: Receiving) {
    this.core = core;
    this.receiving = receiving;
  }

  private find(person: string): LinkRow | null {
    return this.core.row<LinkRow>('SELECT * FROM links WHERE person = ?', person);
  }
  private active(person: string): LinkRow {
    const row = this.find(person);
    if (row?.state !== 'active') throw new ApiError('not_found');
    return row;
  }
  private blocked(person: string): boolean {
    return this.core.row('SELECT 1 AS found FROM blocks WHERE person = ?', person) !== null;
  }
  private count(): number {
    return Number(this.core.row<{ n: number }>('SELECT COUNT(*) AS n FROM links')!.n);
  }

  /** Allowing more is only possible on the phone that rings, with fingerprint or PIN (S3). */
  private mustBeApproved(caller: Caller): void {
    if (caller.approved && caller.rings) return;
    throw new ApiError(caller.rings ? 'approval_required' : 'phone_only');
  }

  // ---------- Invitations ----------

  private invite(id: string): InviteRow | null {
    const row = this.core.row<InviteRow>('SELECT * FROM invites WHERE id = ?', id);
    return row && row.state === 'open' && this.core.now < row.expires_at ? row : null;
  }

  private async secret(invite: string, secret: string, expires: number): Promise<{ secret: string; expires_at: number }> {
    const name = await this.core.ports.keys.hide('code', readSecret(secret)!.key);
    await this.core.ports.ticket(name).write({ kind: 'friend', person: this.core.id, invite, expires_at: expires });
    return { secret, expires_at: expires };
  }

  async createInvite(): Promise<{ invite: string; expires_at: number; qr: object; code: object; link: object }> {
    const { core } = this;
    const now = core.now;
    const invite = randomHex(8);
    core.change(() => {
      const recent = core.rows<InviteRow>('SELECT * FROM invites');
      const lastHour = recent.filter((i) => i.created_at > now - HOUR);
      if (lastHour.length >= LIMITS.invitesPerHour) throw new ApiError('rate_limited', { retryMs: Math.min(...lastHour.map((i) => i.created_at)) + HOUR - now });
      if (recent.filter((i) => i.state === 'open' && now < i.expires_at).length >= LIMITS.pendingInvites || this.count() >= LIMITS.links) throw new ApiError('limit_reached');
      core.put('invites', { id: invite, created_at: now, expires_at: now + LIMITS.linkMs, state: 'open' } satisfies InviteRow);
      core.touch();
    });
    const [qr, code, link] = await Promise.all([
      this.secret(invite, newFriendSecret(), now + LIMITS.qrMs),
      this.secret(invite, newCode(), now + LIMITS.codeMs),
      this.secret(invite, newFriendSecret(), now + LIMITS.linkMs),
    ]);
    return { invite, expires_at: now + LIMITS.linkMs, qr, code, link };
  }

  async renewQr(id: string): Promise<{ secret: string; expires_at: number }> {
    const row = this.invite(id);
    if (!row) throw new ApiError('not_found');
    return this.secret(id, newFriendSecret(), Math.min(this.core.now + LIMITS.qrMs, row.expires_at));
  }

  cancelInvite(id: string): void {
    if (!this.invite(id)) throw new ApiError('not_found');
    this.core.change(() => {
      this.core.run(`UPDATE invites SET state = 'cancelled' WHERE id = ?`, id);
      this.core.touch();
    });
  }

  pendingInvites(): Snapshot['invites'] {
    return this.core.rows<InviteRow>('SELECT * FROM invites').filter((i) => this.invite(i.id)).map((i) => ({ invite: i.id, expires_at: i.expires_at }));
  }

  /** Invented, used, expired, cancelled or from someone blocked: always the same error, and it counts as a failure (S10, S12). */
  private async redeem<T>(text: string, use: (ticket: { person: string; invite: string }) => Promise<T | null>): Promise<T> {
    const { core } = this;
    const secret = readSecret(text);
    if (secret?.kind === 'login') throw new ApiError('wrong_code_kind');
    const fails = () => JSON.parse(core.person().code_fails) as number[];
    const at = core.now;
    core.change(() => core.run('UPDATE person SET code_fails = ?', JSON.stringify(reserveTry(fails(), at))));
    let good = true;
    try {
      const ticket = secret ? await core.ports.ticket(await core.ports.keys.hide('code', secret.key)).read() : null;
      if (ticket?.kind === 'friend' && ticket.person === core.id) throw new ApiError('own_invite');
      const result = ticket?.kind === 'friend' && !this.blocked(ticket.person) ? await use(ticket) : null;
      if (result !== null) return result;
      good = false;
      throw new ApiError('invalid_code');
    } finally {
      if (good && core.exists()) core.change(() => core.run('UPDATE person SET code_fails = ?', JSON.stringify(returnTry(fails(), at))));
    }
  }

  /** Only looks. Opening a link never accepts anything (S13). */
  seeInvite(text: string): Promise<{ name: string; expires_at: number }> {
    return this.redeem(text, ({ person, invite }) => this.core.ports.call(person, { type: 'see_invite', from: this.core.id, data: { invite } }));
  }

  acceptInvite(text: string, grant: GrantSettings | null, caller: Caller): Promise<Link> {
    if (grant) this.mustBeApproved(caller);
    return this.redeem(text, async ({ person, invite }) => {
      const { core } = this;
      const known = this.find(person);
      if (!known && this.count() >= LIMITS.links) throw new ApiError('limit_reached');
      const claimed = await core.ports.call(person, {
        type: 'claim_invite', from: core.id,
        data: { invite, name: core.person().name, terms: grant && termsOf(grant), relink: known?.state !== 'active' },
      });
      if (claimed === null) return null;
      if (typeof claimed === 'string') throw new ApiError(claimed);
      core.change(() => {
        core.put('links', { person, name: claimed.name, state: 'waiting_other', since: core.now, match: claimed.match, options: null, terms: null } satisfies LinkRow);
        this.replaceGrant(person, grant, caller.rings);
        this.receiving.review(false, person);
      });
      return this.view(this.find(person)!);
    });
  }

  // ---------- The other side of an invitation ----------

  peerSeesInvite(from: string, { invite }: PeerCalls['see_invite']['in']): PeerCalls['see_invite']['out'] {
    const row = this.invite(invite);
    return row && !this.blocked(from) ? { name: this.core.person().name, expires_at: row.expires_at } : null;
  }

  /** One step, so of two simultaneous uses only one wins. */
  peerClaims(from: string, o: PeerCalls['claim_invite']['in']): PeerCalls['claim_invite']['out'] {
    const { core } = this;
    const row = this.invite(o.invite);
    if (!row || this.blocked(from)) return null;
    const known = this.find(from);
    if (known?.state === 'active' && !o.relink) return 'already_linked';
    if (!known && this.count() >= LIMITS.links) return 'limit_reached';
    core.run(`UPDATE invites SET state = 'used' WHERE id = ?`, o.invite);
    const numbers = new Set<number>();
    while (numbers.size < 3) numbers.add(10 + (crypto.getRandomValues(new Uint32Array(1))[0]! % 90));
    const options = [...numbers];
    const match = options[crypto.getRandomValues(new Uint32Array(1))[0]! % 3]!;
    core.put('links', {
      person: from, name: o.name, state: 'confirm_here', since: core.now, match, options: JSON.stringify(options), terms: o.terms && JSON.stringify(o.terms),
    } satisfies LinkRow);
    core.touch();
    // The friend is waiting to be confirmed, and the app here may be closed.
    core.tellPhones({ type: 'sync' }, core.now + LIMITS.pendingLinkMs);
    // Linking again starts from zero: nothing they set before may ring until it is confirmed.
    this.receiving.review(false, from);
    return { name: core.person().name, match };
  }

  confirm(person: string, match: number, grant: GrantSettings | null, caller: Caller): Link {
    const { core } = this;
    if (grant) this.mustBeApproved(caller);
    const row = this.find(person);
    if (row?.state !== 'confirm_here' || core.now >= row.since + LIMITS.pendingLinkMs) throw new ApiError('not_found');
    // A wrong number means that whoever accepted may not be the friend: everything starts again (S16).
    const right = row.match === match;
    core.change(() => {
      if (right) {
        core.put('links', { ...row, state: 'active', match: null, options: null } satisfies LinkRow);
        this.replaceGrant(person, grant, caller.rings);
        core.post(person, 'link_confirmed', { terms: grant && termsOf(grant) });
      } else {
        this.drop(person, caller.rings);
        core.post(person, 'link_closed', { match: row.match });
      }
      core.touch();
    });
    if (!right) throw new ApiError('wrong_match');
    return this.view(this.find(person)!);
  }

  peerConfirmed(from: string, terms: Terms | null): void {
    const row = this.find(from);
    // Removed here in the meantime, or it had already arrived. Nothing becomes active without having been accepted here.
    if (row?.state !== 'waiting_other') return;
    this.core.put('links', { ...row, state: 'active', match: null, terms: terms && JSON.stringify(terms) } satisfies LinkRow);
    this.core.touchPhone(false);
  }

  peerClosed(from: string, match: number | null): void {
    const row = this.find(from);
    if (row && row.state !== 'active' && row.match === match) this.drop(from, false);
  }

  // ---------- Links ----------

  /** Deletes the link and what was allowed. Alarms already set by that person stop. */
  private drop(person: string, fromPhone: boolean): void {
    this.core.run('DELETE FROM links WHERE person = ?', person);
    this.core.run('DELETE FROM grants WHERE person = ?', person);
    this.core.touchPhone(fromPhone);
    this.receiving.review(fromPhone, person);
  }

  /** The other one is not told: they will see "not available now", as in any other case (S18, S19). */
  remove(person: string, caller: Caller): void {
    const row = this.find(person);
    if (!row) throw new ApiError('not_found');
    this.core.change(() => {
      this.drop(person, caller.rings);
      if (row.state !== 'active') this.core.post(person, 'link_closed', { match: row.match });
    });
  }

  block(person: string, caller: Caller): void {
    const row = this.find(person);
    if (!row) throw new ApiError('not_found');
    this.core.change(() => {
      this.core.put('blocks', { person, name: row.name, since: this.core.now });
      this.drop(person, caller.rings);
      if (row.state !== 'active') this.core.post(person, 'link_closed', { match: row.match });
    });
  }

  unblock(person: string, caller: Caller): void {
    // Without a phone, `Person` has already checked that the session is enough.
    if (this.core.person().ringer) this.mustBeApproved(caller);
    if (!this.blocked(person)) throw new ApiError('not_found');
    this.core.change(() => {
      this.core.run('DELETE FROM blocks WHERE person = ?', person);
      this.core.touch();
    });
  }

  blocks(): Snapshot['blocked'] {
    return this.core.rows<{ person: string; name: string; since: number }>('SELECT * FROM blocks').map((b) => ({ ...b }));
  }

  // ---------- Permissions ----------

  private replaceGrant(person: string, settings: GrantSettings | null, fromPhone: boolean): void {
    this.core.run('DELETE FROM grants WHERE person = ?', person);
    const seq = this.core.touchPhone(fromPhone && !settings);
    if (!settings) return;
    this.core.put('grants', {
      person, settings: JSON.stringify(settings), granted_at: this.core.now, expires_at: this.core.now + LASTS_MS[settings.lasts], paused_until: 0, suspended: 0, warned: 0, seq,
    } satisfies GrantRow);
  }

  putGrant(person: string, next: GrantSettings, caller: Caller): Link {
    const { core } = this;
    this.active(person);
    core.change(() => {
      const row = this.receiving.grant(person);
      const alive = row !== null && core.now < row.expires_at;
      const old = alive ? (JSON.parse(row.settings) as GrantSettings) : null;
      const expires = old && old.lasts === next.lasts ? row!.expires_at : core.now + LASTS_MS[next.lasts];
      if (old && expires === row!.expires_at && JSON.stringify(old) === JSON.stringify(next)) return;
      const wider = widens(old, next, { old: row?.expires_at ?? 0, next: expires });
      if (wider) this.mustBeApproved(caller);
      // The phone applies a restriction before asking, but a wider permission only with the answer.
      const seq = core.touchPhone(caller.rings && !wider);
      // A pause or a suspension stays: those are lifted on their own, not by the way.
      core.put('grants', {
        person, settings: JSON.stringify(next), granted_at: old ? row!.granted_at : core.now, expires_at: expires,
        paused_until: row?.paused_until ?? 0, suspended: row?.suspended ?? 0, warned: 0, seq,
      } satisfies GrantRow);
      this.receiving.review(caller.rings, person);
      core.post(person, 'terms', { terms: termsOf(next) });
    });
    return this.view(this.find(person)!);
  }

  revoke(person: string, caller: Caller): void {
    this.active(person);
    if (!this.receiving.grant(person)) return;
    this.core.change(() => {
      this.core.run('DELETE FROM grants WHERE person = ?', person);
      this.core.touchPhone(caller.rings);
      this.receiving.review(caller.rings, person);
    });
  }

  /** One tap, on the phone, before it expires and without changing anything (D8). A term chosen on purpose is not extended this way. */
  renew(person: string, caller: Caller): Link {
    const row = this.receiving.grant(person);
    if (!row) throw new ApiError('not_found');
    const { lasts } = JSON.parse(row.settings) as GrantSettings;
    if (!caller.rings) throw new ApiError('phone_only');
    if (this.core.now >= row.expires_at || lasts !== 'idle_90d') throw new ApiError('approval_required');
    this.core.change(() => {
      this.core.run('UPDATE grants SET expires_at = ?, warned = 0, seq = ? WHERE person = ?', this.core.now + LASTS_MS[lasts], this.core.touchPhone(false), person);
      this.receiving.review(false, person);
    });
    return this.view(this.find(person)!);
  }

  private pauseEnd(until: number | null, current: number): number {
    if (until !== null && until <= this.core.now) throw new ApiError('in_past');
    // Pausing is never refused, but making it longer over and over would write without end: past the limit of the day it stays (D48).
    if (until !== null && until > current && current > this.core.now && this.core.spent()) return FOREVER;
    return Math.max(until ?? FOREVER, current);
  }

  /** Never shorter than the pause that is already there: that would be allowing more. */
  pause(person: string, until: number | null, caller: Caller): void {
    const row = this.receiving.grant(person);
    const end = this.pauseEnd(until, row?.paused_until ?? 0);
    if (!row) throw new ApiError('not_found');
    if (end === row.paused_until) return;
    this.core.change(() => {
      this.core.run('UPDATE grants SET paused_until = ?, seq = ? WHERE person = ?', end, this.core.touchPhone(caller.rings), person);
      this.receiving.review(caller.rings, person);
    });
  }

  resume(person: string, caller: Caller): void {
    this.mustBeApproved(caller);
    if (!this.receiving.grant(person)) throw new ApiError('not_found');
    this.core.change(() => {
      this.core.run('UPDATE grants SET paused_until = 0, seq = ? WHERE person = ?', this.core.touchPhone(false), person);
      this.receiving.review(false, person);
    });
  }

  pauseAll(until: number | null, caller: Caller): void {
    const { paused_until: current } = this.core.person();
    const end = this.pauseEnd(until, current);
    if (end === current) return;
    this.core.change(() => {
      this.core.touchPhone(caller.rings);
      this.core.run('UPDATE person SET paused_until = ?', end);
      this.receiving.review(caller.rings);
    });
  }

  resumeAll(caller: Caller): void {
    this.mustBeApproved(caller);
    this.core.change(() => {
      this.core.touchPhone(false);
      this.core.run('UPDATE person SET paused_until = 0');
      this.receiving.review(false);
    });
  }

  peerTerms(from: string, terms: Terms): void {
    const row = this.find(from);
    // Without a visible change nothing moves: it would tell that the other one is there, touching something (S19).
    if (row?.state !== 'active' || row.terms === JSON.stringify(terms)) return;
    this.core.run('UPDATE links SET terms = ? WHERE person = ?', JSON.stringify(terms), from);
    this.core.touch();
  }

  /** That person signed in on a new phone: it could be someone else (S38). */
  peerSuspended(from: string): void {
    if (!this.receiving.grant(from)) return;
    this.core.run('UPDATE grants SET suspended = 1, seq = ? WHERE person = ?', this.core.touchPhone(false), from);
    this.receiving.review(false, from);
    this.core.addNotice('person_changed_phone', from, null);
  }

  trust(person: string, caller: Caller): Link {
    this.mustBeApproved(caller);
    if (!this.receiving.grant(person)) throw new ApiError('not_found');
    this.core.change(() => {
      this.core.run('UPDATE grants SET suspended = 0, seq = ? WHERE person = ?', this.core.touchPhone(false), person);
      this.receiving.review(false, person);
    });
    return this.view(this.find(person)!);
  }

  peerGone(from: string): void {
    this.drop(from, false);
    this.core.run('DELETE FROM blocks WHERE person = ?', from);
    this.receiving.forgetPerson(from);
  }

  // ---------- Views ----------

  private view(row: LinkRow): Link {
    const active = row.state === 'active';
    return {
      person: row.person, name: row.name, state: row.state, since: row.since,
      match: row.state === 'waiting_other' ? row.match : null,
      match_options: row.state === 'confirm_here' && row.options ? (JSON.parse(row.options) as number[]) : null,
      they_allow: active && row.terms ? (JSON.parse(row.terms) as Terms) : null,
      i_allow: active ? this.grantView(row.person) : null,
    };
  }

  private grantView(person: string): Grant | null {
    const row = this.receiving.grant(person);
    if (!row) return null;
    return {
      settings: JSON.parse(row.settings) as GrantSettings, granted_at: row.granted_at, expires_at: row.expires_at, paused: pauseView(row.paused_until, this.core.now),
      suspended: row.suspended === 1, on_phone: (this.core.ringer()?.applied ?? 0) >= row.seq,
    };
  }

  list(): Link[] {
    const { now } = this.core;
    return this.core.rows<LinkRow>('SELECT * FROM links').filter((l) => l.state === 'active' || now < l.since + LIMITS.pendingLinkMs).map((l) => this.view(l));
  }
  one = (person: string): Link => this.view(this.active(person));
  terms(person: string): Terms | null {
    const { terms } = this.active(person);
    return terms ? (JSON.parse(terms) as Terms) : null;
  }

  // ---------- Time ----------

  tick(): void {
    const { now } = this.core;
    this.core.run('DELETE FROM invites WHERE expires_at <= ?', now);
    this.core.run('DELETE FROM challenges WHERE expires_at <= ?', now);
    this.core.run('DELETE FROM notices WHERE created_at <= ?', now - 7 * 86_400_000);
    for (const row of this.core.rows<LinkRow>(`SELECT * FROM links WHERE state != 'active' AND since <= ?`, now - LIMITS.pendingLinkMs)) this.drop(row.person, false);
  }

  nextWake(): number[] {
    return [
      ...this.core.rows<InviteRow>('SELECT * FROM invites').map((i) => i.expires_at),
      ...this.core.rows<{ expires_at: number }>('SELECT expires_at FROM challenges').map((c) => c.expires_at),
      ...this.core.rows<{ created_at: number }>('SELECT created_at FROM notices').map((n) => n.created_at + 7 * 86_400_000),
      ...this.core.rows<LinkRow>(`SELECT * FROM links WHERE state != 'active'`).map((l) => l.since + LIMITS.pendingLinkMs),
    ];
  }
}

export const pauseView = (until: number, now: number): { until: number | null } | null => (until <= now ? null : { until: until >= FOREVER ? null : until });
