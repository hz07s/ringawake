import { isDeepStrictEqual } from 'node:util';
import { matchRoute } from '@wake/contract';
import type { AlarmState, CreatedAlarms, GrantSettings, Link, LiveMessage, Outgoing, PushMessage } from '@wake/contract';
import { PushMessage as PushSchema } from '@wake/contract';
import { Client } from '../../tools/src/client.ts';
import type { Fetch } from '../../tools/src/client.ts';
import { FakeFcm } from '../../tools/src/fake-fcm.ts';
import type { Trouble } from '../../tools/src/fake-fcm.ts';
import { Phone } from '../../tools/src/phone.ts';
import { readConfig } from '../src/config.ts';
import { NodeServer } from '../src/node-server.ts';
import type { NodeServerOptions } from '../src/node-server.ts';
import type { PushRequest, PushSender } from '../src/push.ts';
import { Keys } from '../src/secrets.ts';

export const SERVER = 'http://server';
export const SECOND = 1000;
export const MINUTE = 60 * SECOND;
export const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;
/** Wednesday 30 December 2026, 06:40 in Arequipa. */
export const T0 = Date.parse('2026-12-30T11:40:00Z');

export interface WorldOptions extends Partial<NodeServerOptions> {
  start?: number;
  trouble?: Trouble;
  random?: () => number;
}

/** Server, FCM and phones in one process, with a clock that only moves by hand. */
export class World {
  time: number;
  readonly fcm: FakeFcm;
  readonly server: NodeServer;
  readonly phones: Phone[] = [];
  readonly pushes: PushRequest[] = [];
  /** Every answer, as text: to look for what must not be there. */
  readonly answers: string[] = [];
  push: PushSender;
  /** Phones without a network. */
  readonly offline = new Set<Client>();
  /** Phones that are turned off: they do not even ring. */
  readonly off = new Set<Client>();
  /** Addresses of the clients that do not use the common one. */
  readonly addresses = new Map<Client, string>();

  constructor(o: WorldOptions = {}) {
    this.time = o.start ?? T0;
    const now = () => this.time;
    this.fcm = new FakeFcm({ now, ...(o.trouble && { trouble: o.trouble }), ...(o.random && { random: o.random }) });
    this.push = {
      send: async (request) => {
        const data = PushSchema.safeParse(request.data);
        if (!data.success || !isDeepStrictEqual(data.data, request.data)) throw new Error(`Push outside the contract: ${JSON.stringify(request.data)}`);
        this.pushes.push(request);
        return this.fcm.accept(request.target.id, request.data as unknown as Record<string, string>, request.ttlMs, request.urgent);
      },
    };
    this.server = new NodeServer({
      ...readConfig({}), signupLimits: { perDay: 1e6, perAddressPerDay: 1e6, perNetworkPerDay: 1e6 }, allowedOrigins: ['https://web.test'],
      dataDir: null, keys: new Keys('test-key-test-key-test-key-test-key'), push: { send: (r) => this.push.send(r) }, brake: async () => true, now, manualTime: true, ...o,
    });
  }

  /** Every good answer must be exactly what the contract says, without one more field (S17). */
  private fetchOf(client: () => Client): Fetch {
    return async (url, init) => {
      if (this.offline.has(client())) throw new TypeError('no network');
      const response = await this.server.fetch(new Request(url, init), this.addresses.get(client()) ?? '10.0.0.1');
      const text = await response.clone().text();
      this.answers.push(text);
      const match = matchRoute(init.method!, new URL(url).pathname);
      if (response.ok && match) {
        const body = JSON.parse(text) as unknown;
        const parsed = match.route.answer.safeParse(body);
        if (!parsed.success || !isDeepStrictEqual(parsed.data, body)) throw new Error(`${match.name} answers outside the contract: ${text} ${parsed.error?.message ?? ''}`);
      }
      return response;
    };
  }

  phone(zone?: string, skew = 0): Phone {
    const phone: Phone = new Phone({ server: SERVER, fetch: this.fetchOf(() => phone), clock: () => this.time + skew, ...(zone && { zone }) });
    return phone;
  }

  async person(name: string, zone?: string): Promise<Phone> {
    const phone = this.phone(zone);
    await phone.register(name);
    this.phones.push(phone);
    return phone;
  }

  webClient(): Client {
    const client: Client = new Client({ server: SERVER, fetch: this.fetchOf(() => client), origin: 'https://web.test' });
    return client;
  }

  async webPerson(name: string, zone = 'America/Lima'): Promise<Client> {
    const client = this.webClient();
    client.enter(await client.call('createPerson', { body: { kind: 'web', name, label: 'Firefox', zone } }));
    return client;
  }

  /** The browser of someone who already has a phone. */
  async browserOf(phone: Phone): Promise<Client> {
    const client = this.webClient();
    const { code, claim } = await client.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'web', label: 'Chrome' } });
    await phone.call('approveLogin', { body: { code }, approve: true });
    const { session } = await client.call<{ session: Parameters<Client['enter']>[0] }>('claimLogin', { body: { kind: 'web', label: 'Chrome', zone: 'America/Lima', code, claim } });
    client.enter(session);
    return client;
  }

  /** `waker` will be able to wake `sleeper`. */
  async link(waker: Client, sleeper: Phone, grant: Partial<GrantSettings> = {}, back: Partial<GrantSettings> | null = null): Promise<void> {
    const { link } = await waker.call<{ link: { secret: string } }>('createInvite');
    const accepted = await sleeper.call<{ link: Link }>('acceptInvite', { body: { secret: link.secret, grant }, approve: true });
    await waker.call('confirmLink', { params: { person: sleeper.person }, body: { match: accepted.link.match, grant: back }, approve: back !== null });
    await this.server.settled();
    await sleeper.synchronize();
    if (waker instanceof Phone) await waker.synchronize();
  }

  /** The account changes to another phone, approved from the one it had. */
  async changePhone(old: Phone, zone?: string, skew = 0): Promise<Phone> {
    const phone = this.phone(zone, skew);
    const { code, claim } = await phone.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'android', label: 'New' } });
    await old.call('approveLogin', { body: { code }, approve: true });
    const { session } = await phone.call<{ session: Parameters<Client['enter']>[0] }>('claimLogin', {
      body: { kind: 'android', label: 'New', zone: phone.zone, approval_key: phone.key.publicKey, push: { kind: 'fid', id: phone.push_id }, code, claim },
    });
    phone.enter(session);
    this.phones.push(phone);
    phone.needsSync = true;
    return phone;
  }

  /** Its messages arrive, its copy has no permission and the network goes away before asking: the only way in which a phone refuses by itself (D60). */
  async refuseAlone(phone: Phone): Promise<void> {
    await this.server.settled();
    phone.grants.clear();
    for (const { data } of this.fcm.take(phone.push_id)) phone.receive(data);
    this.offline.add(phone);
    await phone.synchronize().catch(() => {});
    this.offline.delete(phone);
  }

  private requests = 0;
  async create(from: Client, to: Client | Client[], o: { kind?: 'now' } | { kind: 'at'; date: string; local_time: string; repeat?: { weekdays: number[] } } = {}, more: Record<string, unknown> = {}): Promise<CreatedAlarms> {
    return from.call<CreatedAlarms>('createAlarm', {
      body: { kind: 'now', ...o, request_id: `request-${String(this.requests++).padStart(12, '0')}`, to: [to].flat().map((c) => c.person), ...more },
    });
  }

  /** What whoever set it sees now. Null = it is no longer shown. */
  async see(from: Client, id: string): Promise<Outgoing | null> {
    return (await from.sync()).outgoing.find((o) => o.alarm === id) ?? null;
  }
  state = async (from: Client, id: string): Promise<AlarmState | null> => (await this.see(from, id))?.state ?? null;

  /** Delivers everything that is due at this instant, until there is nothing left. */
  async settle(): Promise<void> {
    for (let turn = 0; turn < 50; turn++) {
      await this.server.settled();
      await this.server.runDue();
      let moved = false;
      for (const phone of this.phones) {
        if (this.off.has(phone)) continue;
        phone.tick();
        if (this.offline.has(phone)) continue;
        for (const { data } of this.fcm.take(phone.push_id)) {
          phone.receive(data);
          moved = true;
        }
        phone.tick();
        try {
          if (phone.queue.length > 0) {
            await phone.upload();
            moved = true;
          }
          if (phone.needsSync) {
            await phone.synchronize();
            moved = true;
          }
        } catch (error) {
          // Its session was closed: it forgets what belongs to others.
          if (!(error instanceof Error && /unauthorized/.test(error.message))) throw error;
          phone.signedOut();
        }
      }
      if (!moved && this.server.nextWake() > this.time) return;
    }
    throw new Error('It never settles');
  }

  /** Moves the clock, stopping at everything that happens on the way. */
  async advance(ms: number): Promise<void> {
    const end = this.time + ms;
    await this.settle();
    for (;;) {
      const next = Math.min(this.remind(), this.server.nextWake(), this.fcm.next(), ...this.phones.filter((p) => !this.off.has(p)).map((p) => this.time + p.untilNext()));
      if (next > end) break;
      this.time = Math.max(this.time + 1, next);
      this.remind();
      await this.settle();
    }
    this.time = end;
    await this.settle();
  }

  /** As WorkManager does: every 6 hours, with a network. */
  private readonly nextSync = new Map<Phone, number>();
  private remind(): number {
    for (const phone of this.phones) {
      if (this.time < (this.nextSync.get(phone) ?? 0)) continue;
      if (this.nextSync.has(phone)) phone.needsSync = true;
      this.nextSync.set(phone, this.time + 6 * HOUR);
    }
    return Math.min(Infinity, ...this.nextSync.values());
  }

  /** Devices whose live channel the server cut, with the code. */
  readonly cut: [string, number][] = [];
  live(client: Client): LiveMessage[] {
    const messages: LiveMessage[] = [];
    const entry = (this.server as unknown as { people: Map<string, { sockets: Map<unknown, string> }> }).people.get(client.person)!;
    entry.sockets.set({ send: (text: string) => messages.push(JSON.parse(text) as LiveMessage), close: (code: number) => this.cut.push([client.device, code]) }, client.device);
    return messages;
  }

  pushesTo(phone: Phone, type?: PushMessage['type']): PushMessage[] {
    return this.pushes.filter((p) => p.target.id === phone.push_id && (!type || p.data.type === type)).map((p) => p.data);
  }

  close = (): Promise<void> => this.server.close();
}

/** Mulberry32: the same seed gives the same run. */
export function seeded(seed: number): () => number {
  let a = seed;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
