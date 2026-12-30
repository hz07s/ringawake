/** Cloudflare: the Worker is the door, and each person lives in their own Durable Object with SQLite (D3). */
import type { DurableObjectNamespace, DurableObjectState, DurableObjectStorage, RateLimit, WebSocket as CfWebSocket } from '@cloudflare/workers-types';
// @ts-expect-error It only exists inside Workers, and its types would replace those of the DOM in the shared code.
import { DurableObject as Base } from 'cloudflare:workers';
import { matchRoute } from '@wake/contract';
import { readConfig } from './config.ts';
import type { Env as Variables } from './config.ts';
import { SAFETY_MS } from './core.ts';
import type { PeerMessage } from './core.ts';
import type { Database, Row, SqlValue } from './database.ts';
import { ApiError, errorResponse, logFailure } from './errors.ts';
import { handleFront } from './front.ts';
import type { FrontPorts } from './front.ts';
import { Gate } from './gate.ts';
import { Person } from './person.ts';
import type { NewSession } from './person.ts';
import { FcmV1Sender, readServiceAccount } from './push.ts';
import type { PushSender } from './push.ts';
import { Keys } from './secrets.ts';
import { Ticket } from './ticket.ts';
import type { StoredTicket, TicketPort } from './ticket.ts';

export interface Env extends Variables {
  PEOPLE: DurableObjectNamespace;
  TICKETS: DurableObjectNamespace;
  GATES: DurableObjectNamespace;
  ADDRESS_BRAKE: RateLimit;
  PERSON_BRAKE: RateLimit;
  /** Secret, 32 characters or more. Changing it closes every session. */
  TOKEN_KEY?: string;
  /** `1` prints how many rows each object writes. Only to measure on this computer. */
  MEASURE?: string;
}

declare const WebSocketPair: new () => { 0: CfWebSocket; 1: CfWebSocket };
declare const WebSocketRequestResponsePair: new (request: string, response: string) => never;
const DurableObject = Base as new (ctx: DurableObjectState, env: Env) => { ctx: DurableObjectState; env: Env };

const SOCKETS_PER_DEVICE = 4;

let keys: Keys | null = null;
function theKeys(env: Env): Keys {
  if (!keys && (env.TOKEN_KEY ?? '').length < 32) {
    console.error('The secret TOKEN_KEY is missing or too short');
    throw new ApiError('internal');
  }
  return (keys ??= new Keys(env.TOKEN_KEY!));
}
/** One per process: the access token of Google is shared by every object in it. */
let push: PushSender | null = null;
function thePush(env: Env): PushSender {
  if (push) return push;
  if (!env.FCM_SERVICE_ACCOUNT) {
    console.error('The secret FCM_SERVICE_ACCOUNT is missing: no phone is told anything');
    return { send: async () => 'retry' };
  }
  return (push = new FcmV1Sender(readServiceAccount(env.FCM_SERVICE_ACCOUNT), { now: Date.now, ...(env.FCM_ENDPOINT && { endpoint: env.FCM_ENDPOINT }) }));
}

class ObjectDatabase implements Database {
  written = 0;
  private readonly storage: DurableObjectStorage;
  private readonly wrote: ((rows: number, what: string) => void) | null;
  constructor(storage: DurableObjectStorage, wrote: ((rows: number, what: string) => void) | null = null) {
    this.storage = storage;
    this.wrote = wrote;
  }
  query(sql: string, ...params: SqlValue[]): Iterable<Row> {
    const cursor = this.storage.sql.exec(sql, ...params);
    const rows = cursor.toArray() as Row[];
    this.written += cursor.rowsWritten;
    if (cursor.rowsWritten > 0) this.wrote?.(cursor.rowsWritten, /^\s*\w+( TABLE| INTO| FROM| OR \w+ INTO)? \w+/i.exec(sql)?.[0] ?? '');
    return rows;
  }
  transaction<T>(work: () => T): T {
    return this.storage.transactionSync(work);
  }
  destroy(): Promise<void> {
    return this.storage.deleteAll();
  }
}

/** The methods of the object of a person, as another object sees them. */
interface PersonStub {
  create(name: string, session: NewSession): Promise<Failure | null>;
  openSession(session: NewSession): Promise<Failure | null>;
  peer(message: PeerMessage): Promise<unknown>;
  fetch(request: Request): Promise<Response>;
}
/** Errors lose their class when they cross between objects. */
type Failure = { code: ApiError['code'] };
async function caught(work: Promise<void>): Promise<Failure | null> {
  try {
    await work;
    return null;
  } catch (error) {
    if (error instanceof ApiError) return { code: error.code };
    throw error;
  }
}
const rethrow = (failure: Failure | null): void => {
  if (failure) throw new ApiError(failure.code);
};
const at = <T>(namespace: DurableObjectNamespace, name: string): T => namespace.get(namespace.idFromName(name)) as unknown as T;

interface TicketStub extends Omit<TicketPort, 'write'> { write(ticket: StoredTicket): Promise<void> }

export class PersonObject extends DurableObject {
  private readonly person: Person;
  private wakeAt = 0;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    const id = ctx.id.name!;
    const measure = env.MEASURE === '1' ? (rows: number, what: string) => console.log(`rows ${id.slice(0, 4)} ${rows} ${what}`) : null;
    this.person = new Person({
      id, now: Date.now, db: new ObjectDatabase(ctx.storage, measure), keys: theKeys(env), push: thePush(env),
      ticket: (name) => at<TicketStub>(env.TICKETS, name),
      live: {
        send: (message) => {
          for (const socket of ctx.getWebSockets()) quietly(() => socket.send(JSON.stringify(message)));
        },
        close: (device) => {
          for (const socket of ctx.getWebSockets(device)) quietly(() => socket.close(4001));
        },
      },
      // An object cannot wait for itself.
      call: async (person, message) => (person === id ? this.person.receive(message) : at<PersonStub>(env.PEOPLE, person).peer(message)) as never,
      wakeAt: (time) => {
        // Only brings it forward: each change is a written row, and waking too early does nothing. One that is due is about to
        // run, and replacing it would delay what it had to do; if it is long overdue, it was lost.
        if (this.wakeAt > Date.now() - SAFETY_MS && time >= this.wakeAt) return;
        this.wakeAt = time;
        measure?.(1, 'setAlarm');
        void ctx.storage.setAlarm(time);
      },
      background: (work) => ctx.waitUntil(work),
    });
    void ctx.blockConcurrencyWhile(async () => {
      this.wakeAt = (await ctx.storage.getAlarm()) ?? 0;
    });
    // Answered without waking the object, so an idle connection costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
  }

  create(name: string, session: NewSession): Promise<Failure | null> {
    return caught(this.person.create(name, session));
  }
  openSession(session: NewSession): Promise<Failure | null> {
    return caught(this.person.openSession(session));
  }
  peer(message: PeerMessage): unknown {
    return this.person.receive(message);
  }

  async fetch(request: Request): Promise<Response> {
    if (matchRoute(request.method, new URL(request.url).pathname)?.name !== 'live') return this.person.handle(request);
    try {
      if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') throw new ApiError('bad_request');
      const device = await this.person.mayListen(request);
      const own = this.ctx.getWebSockets(device);
      if (own.length >= SOCKETS_PER_DEVICE) quietly(() => own[0]!.close(1013));
      const pair = new WebSocketPair();
      this.ctx.acceptWebSocket(pair[1], [device]);
      return new Response(null, { status: 101, webSocket: pair[0] } as ResponseInit);
    } catch (error) {
      return errorResponse(error);
    }
  }

  async alarm(): Promise<void> {
    this.wakeAt = 0;
    try {
      await this.person.tick();
    } catch (error) {
      // Cloudflare gives up after a few failures in a row; this does not.
      logFailure('timer', error);
      this.wakeAt = Date.now() + 30_000;
      await this.ctx.storage.setAlarm(this.wakeAt);
    }
  }

  /** The channel only goes from the server to the devices. */
  webSocketMessage(): void {}
  webSocketError(): void {}
}

function quietly(work: () => void): void {
  try {
    work();
  } catch {
    // It was closing. The device will ask again when it reconnects.
  }
}

/** One code. It disappears by itself when it expires. */
export class TicketObject extends DurableObject {
  private readonly ticket = new Ticket(new ObjectDatabase(this.ctx.storage), Date.now);
  async write(ticket: StoredTicket): Promise<void> {
    this.ticket.write(ticket);
    await this.ctx.storage.setAlarm(ticket.expires_at);
  }
  read(): StoredTicket | null {
    return this.ticket.read();
  }
  approve(person: string): boolean {
    return this.ticket.approve(person);
  }
  claim(claim: string, device: 'web' | 'android'): { person: string | null } | null {
    return this.ticket.claim(claim, device);
  }
  alarm(): Promise<void> {
    return this.ctx.storage.deleteAll();
  }
}

/** Limits by address. It disappears by itself at the end of the day. */
export class GateObject extends DurableObject {
  private readonly gate = new Gate(new ObjectDatabase(this.ctx.storage), Date.now);
  private async forgetLater(): Promise<void> {
    if ((await this.ctx.storage.getAlarm()) === null) await this.ctx.storage.setAlarm(Gate.forgetAt(Date.now()));
  }
  /** Milliseconds to wait, or null if it may go on. */
  private async limited(work: () => void): Promise<{ code: 'rate_limited' | 'too_many_attempts'; seconds: number } | null> {
    try {
      work();
      await this.forgetLater();
      return null;
    } catch (error) {
      if (error instanceof ApiError && (error.code === 'rate_limited' || error.code === 'too_many_attempts')) return { code: error.code, seconds: Number(error.headers['retry-after']) };
      throw error;
    }
  }
  takeSignup(address: string, network: string) {
    return this.limited(() => this.gate.takeSignup(address, network, readConfig(this.env).signupLimits));
  }
  async reserveTry(): Promise<{ at: number } | { code: 'rate_limited' | 'too_many_attempts'; seconds: number }> {
    let mark = 0;
    return (await this.limited(() => { mark = this.gate.reserveTry(); })) ?? { at: mark };
  }
  returnTry(mark: number): void {
    this.gate.returnTry(mark);
  }
  alarm(): Promise<void> {
    return this.ctx.storage.deleteAll();
  }
}

const refuse = ({ code, seconds }: { code: 'rate_limited' | 'too_many_attempts'; seconds: number }): never => {
  throw new ApiError(code, { retryMs: seconds * 1000 });
};

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    try {
      const gate = (name: string) => at<GateObject>(env.GATES, name);
      const brakes = { address: env.ADDRESS_BRAKE, person: env.PERSON_BRAKE };
      const ports: FrontPorts = {
        address: request.headers.get('cf-connecting-ip') ?? 'unknown', now: Date.now, keys: theKeys(env),
        brake: async (kind, key) => (await brakes[kind].limit({ key })).success,
        gate: {
          takeSignup: async (address, network) => {
            const limited = await gate('signups').takeSignup(address, network);
            if (limited) refuse(limited);
          },
          reserveTry: async (address) => {
            const answer = await gate(address).reserveTry();
            return 'at' in answer ? answer.at : refuse(answer);
          },
          returnTry: async (address, mark) => { await gate(address).returnTry(mark); },
        },
        ticket: (name) => at<TicketStub>(env.TICKETS, name),
        createPerson: async (id, name, session) => rethrow(await at<PersonStub>(env.PEOPLE, id).create(name, session)),
        openSession: async (id, session) => rethrow(await at<PersonStub>(env.PEOPLE, id).openSession(session)),
        forward: (id, forwarded) => at<PersonStub>(env.PEOPLE, id).fetch(forwarded),
      };
      return await handleFront(request, readConfig(env), ports);
    } catch (error) {
      return errorResponse(error);
    }
  },
};
