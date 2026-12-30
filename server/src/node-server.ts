/** The server on a normal computer: one SQLite file per person, instead of one Durable Object. For tests and for development. */
import { existsSync, mkdirSync, readdirSync } from 'node:fs';
import { createServer } from 'node:http';
import type { IncomingMessage, Server, ServerResponse } from 'node:http';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import type { Duplex } from 'node:stream';
import { WebSocketServer } from 'ws';
import type { WebSocket } from 'ws';
import type { Config } from './config.ts';
import type { PeerCall, PeerCalls, PeerMessage } from './core.ts';
import { errorResponse, logFailure } from './errors.ts';
import { PER_MINUTE, handleFront } from './front.ts';
import type { Brake, FrontPorts } from './front.ts';
import { Gate } from './gate.ts';
import { NodeDatabase } from './node-database.ts';
import { Person } from './person.ts';
import type { PushSender } from './push.ts';
import type { Keys } from './secrets.ts';
import { Ticket } from './ticket.ts';
import type { TicketPort } from './ticket.ts';

export interface NodeServerOptions extends Config {
  /** Folder of the databases; null = in memory. */
  dataDir: string | null;
  keys: Keys;
  push: PushSender;
  now?: () => number;
  brake?: Brake;
  /** Behind a proxy of yours that adds `x-forwarded-for`. */
  trustProxy?: boolean;
  /** The clock is moved by hand with `runDue`. */
  manualTime?: boolean;
  /** Only for the tests: the limit of rows of a day (D48). */
  rowsPerDay?: number;
  /** Only for the tests: a call between objects that fails. `after`: it was done, but the answer is lost. */
  breakCall?: (person: string, type: PeerCall) => Failure | Slow;
}

type Failure = boolean | 'after';
/** It waits before being done, or before the answer comes back. While it waits, the process can die. */
export type Slow = { before: Promise<Failure> } | { after: Promise<boolean> };

const MAX_KEYS = 20_000;
const SOCKETS_PER_DEVICE = 4;
const LONGEST_TIMER_MS = 2 ** 31 - 1;

export function memoryBrake(now: () => number): Brake {
  let minute = 0;
  const counts = new Map<string, number>();
  return async (kind, key) => {
    const current = Math.floor(now() / 60_000);
    if (current !== minute || counts.size > MAX_KEYS) counts.clear();
    minute = current;
    const id = `${kind} ${key}`;
    const count = (counts.get(id) ?? 0) + 1;
    counts.set(id, count);
    return count <= PER_MINUTE[kind];
  };
}

class Entry {
  readonly db: NodeDatabase;
  readonly person: Person;
  readonly sockets = new Map<WebSocket, string>();
  wakeAt = Infinity;
  /** The process it was in died. */
  dead = false;
  /** As in Cloudflare, each new wake-up is a written row. */
  wakeWrites = 0;
  timer: NodeJS.Timeout | undefined;
  constructor(db: NodeDatabase, build: (entry: Entry) => Person) {
    this.db = db;
    this.person = build(this);
  }
}

export class NodeServer {
  private readonly o: NodeServerOptions;
  private readonly now: () => number;
  private readonly people = new Map<string, Entry>();
  private readonly gates = new Map<string, { db: NodeDatabase; gate: Gate; until: number }>();
  private readonly tickets = new Map<string, { db: NodeDatabase; ticket: Ticket; until: number }>();
  private readonly front: Omit<FrontPorts, 'address'>;
  private readonly working = new Set<Promise<void>>();
  private closed = false;
  private death = Promise.withResolvers<never>();

  constructor(options: NodeServerOptions) {
    this.o = options;
    this.now = options.now ?? Date.now;
    if (options.dataDir) for (const folder of ['people', 'small']) mkdirSync(join(options.dataDir, folder), { recursive: true });
    this.front = {
      now: this.now, keys: options.keys, brake: options.brake ?? memoryBrake(this.now), ticket: (name) => this.ticket(name),
      gate: {
        takeSignup: async (address, network) => this.gate('signups').takeSignup(address, network, options.signupLimits),
        reserveTry: async (address) => this.gate(address).reserveTry(),
        returnTry: async (address, at) => this.gate(address).returnTry(at),
      },
      createPerson: (id, name, session) => this.entry(id).person.create(name, session),
      openSession: (id, session) => this.entry(id).person.openSession(session),
      forward: (id, request) => this.entry(id).person.handle(request),
    };
    // What was pending when it was turned off.
    if (options.dataDir) for (const file of readdirSync(join(options.dataDir, 'people'))) if (file.endsWith('.db')) this.entry(file.slice(0, -3)).person.schedule();
  }

  /** The names are always hexadecimal, so they cannot leave the folder. */
  private open(folder: 'people' | 'small', name: string): NodeDatabase {
    return new NodeDatabase(this.o.dataDir ? join(this.o.dataDir, folder, `${name}.db`) : ':memory:');
  }

  private entry(id: string, db?: NodeDatabase): Entry {
    const known = this.people.get(id);
    if (known) return known;
    const entry = new Entry(db ?? this.open('people', id), (self) => new Person({
      id, now: this.now, db: self.db, keys: this.o.keys, push: { send: (request) => this.unlessDead(self, this.o.push.send(request)) }, ticket: (name) => this.ticket(name),
      live: {
        send: (message) => {
          for (const socket of self.sockets.keys()) socket.send(JSON.stringify(message));
        },
        close: (device) => {
          for (const [socket, owner] of [...self.sockets]) {
            if (owner !== device) continue;
            // It hears nothing more, even if it takes long to close.
            self.sockets.delete(socket);
            socket.close(4001);
          }
        },
      },
      // Copied, as between objects of Cloudflare: nobody keeps a reference to what belongs to another.
      call: async <K extends PeerCall>(person: string, message: PeerMessage<K>): Promise<PeerCalls[K]['out']> => {
        const how = this.o.breakCall?.(person, message.type) ?? false;
        const sent = structuredClone(message);
        // Already on its way: it arrives even if whoever sent it dies.
        const broken = typeof how === 'object' && 'before' in how ? await how.before : how;
        if (broken === true) throw new Error('unreachable');
        const answer = structuredClone(this.entry(person).person.receive(sent));
        if (self.dead) return new Promise<never>(() => {});
        if (broken === 'after' || (typeof broken === 'object' && await this.unlessDead(self, broken.after))) throw new Error('unreachable');
        return answer;
      },
      wakeAt: (time) => this.wakeAt(self, time),
      background: (work) => this.track(work),
      ...(this.o.rowsPerDay !== undefined && { rowsPerDay: this.o.rowsPerDay }),
    }));
    this.people.set(id, entry);
    return entry;
  }

  /** What a dead process was waiting for never comes back to it. */
  private async unlessDead<T>(self: Entry, work: Promise<T>): Promise<T> {
    const done = await work.then((value) => () => value, (error: unknown) => () => { throw error; });
    return self.dead ? new Promise<never>(() => {}) : done();
  }

  private track(work: Promise<void>): void {
    this.working.add(work);
    void work.finally(() => this.working.delete(work));
  }

  /** Only brings it forward. Being woken too early does nothing and asks again. */
  private wakeAt(entry: Entry, time: number): void {
    if (this.closed || entry.dead || time >= entry.wakeAt) return;
    entry.wakeAt = time;
    entry.wakeWrites++;
    if (this.o.manualTime) return;
    clearTimeout(entry.timer);
    entry.timer = setTimeout(() => this.track(this.wake(entry)), Math.min(Math.max(0, time - this.now()), LONGEST_TIMER_MS));
  }

  private async wake(entry: Entry): Promise<void> {
    entry.wakeAt = Infinity;
    try {
      await entry.person.tick();
    } catch (error) {
      logFailure('timer', error);
      this.wakeAt(entry, this.now() + 30_000);
    }
  }

  /** The next time at which something happens by itself. */
  nextWake(): number {
    return Math.min(Infinity, ...[...this.people.values()].map((e) => e.wakeAt));
  }

  /** Wakes whoever is due. */
  async runDue(): Promise<void> {
    for (const entry of [...this.people.values()]) if (entry.wakeAt <= this.now()) await this.wake(entry);
    await this.settled();
  }

  /** Nobody is still delivering anything. */
  async settled(): Promise<void> {
    while (this.working.size > 0) await Promise.all(this.working);
  }

  private small<T extends object>(map: Map<string, T & { db: NodeDatabase; until: number }>): void {
    for (const [name, { db, until }] of map) {
      if (this.now() < until) continue;
      db.destroy();
      db.close();
      map.delete(name);
    }
  }

  private gate(name: string): Gate {
    this.small(this.gates);
    let found = this.gates.get(name);
    if (!found) {
      const db = this.open('small', `gate-${name}`);
      this.gates.set(name, (found = { db, gate: new Gate(db, this.now), until: Gate.forgetAt(this.now()) }));
    }
    return found.gate;
  }

  private ticket(name: string): TicketPort {
    this.small(this.tickets);
    const find = (until: number): Ticket => {
      let found = this.tickets.get(name);
      if (!found) {
        const db = this.open('small', `ticket-${name}`);
        this.tickets.set(name, (found = { db, ticket: new Ticket(db, this.now), until }));
      }
      found.until = Math.max(found.until, until);
      return found.ticket;
    };
    const known = (): Ticket | null => {
      if (this.tickets.has(name)) return find(0);
      // After a restart the file may still be there. Invented codes do not create files.
      const file = this.o.dataDir && join(this.o.dataDir, 'small', `ticket-${name}.db`);
      return file && existsSync(file) ? find(this.now() + 86_400_000) : null;
    };
    return {
      write: async (ticket) => find(ticket.expires_at).write(ticket),
      read: async () => known()?.read() ?? null,
      approve: async (person) => known()?.approve(person) ?? false,
      claim: async (claim, device) => known()?.claim(claim, device) ?? null,
    };
  }

  /** For the tests: the database of one person, and rows written since it started. */
  inspect(person: string): { db: NodeDatabase; rowsWritten: number } | null {
    const entry = this.people.get(person);
    return entry ? { db: entry.db, rowsWritten: entry.db.written + entry.wakeWrites } : null;
  }

  /** For the tests: as if the process had died and started again, also in the middle of a call. Only the databases are left. */
  forgetMemory(): void {
    const old = [...this.people];
    for (const [id, entry] of old) {
      clearTimeout(entry.timer);
      entry.dead = true;
      this.people.delete(id);
    }
    this.working.clear();
    this.death.promise.catch(() => {});
    this.death.reject(new TypeError('no network: the server died'));
    this.death = Promise.withResolvers<never>();
    for (const [id, { db }] of old) this.entry(id, db).person.schedule();
  }

  async fetch(request: Request, address = 'local'): Promise<Response> {
    return Promise.race([handleFront(request, this.o, { ...this.front, address }), this.death.promise]);
  }

  /** The device that may listen, or the refusal. */
  private async admitLive(request: Request, address: string): Promise<{ person: string; device: string } | Response> {
    let found: { person: string; device: string } | null = null;
    const response = await handleFront(request, this.o, {
      ...this.front, address,
      forward: async (person, forwarded) => {
        try {
          found = { person, device: await this.entry(person).person.mayListen(forwarded) };
          return new Response(null);
        } catch (error) {
          return errorResponse(error);
        }
      },
    });
    return found ?? response;
  }

  async listen(port: number, host = '127.0.0.1'): Promise<{ url: string; close(): Promise<void> }> {
    const http = createServer((req, res) => void this.answer(req, res));
    // Slow clients cannot hold connections open.
    http.headersTimeout = 15_000;
    http.requestTimeout = 60_000;
    const wss = this.attachLive(http);
    await new Promise<void>((resolve, reject) => {
      http.once('error', reject);
      http.listen(port, host, resolve);
    });
    const address = http.address() as { port: number };
    return {
      url: `http://${host}:${address.port}`,
      close: async () => {
        for (const client of wss.clients) client.terminate();
        await new Promise<void>((resolve) => {
          http.close(() => resolve());
          http.closeAllConnections();
        });
        await this.close();
      },
    };
  }

  async close(): Promise<void> {
    this.closed = true;
    for (const { timer } of this.people.values()) clearTimeout(timer);
    await this.settled();
    for (const { db } of [...this.people.values(), ...this.gates.values(), ...this.tickets.values()]) db.close();
    for (const map of [this.people, this.gates, this.tickets]) map.clear();
  }

  private toRequest(req: IncomingMessage, withBody: boolean): Request {
    const headers = new Headers();
    for (const [name, value] of Object.entries(req.headers)) if (value !== undefined) headers.set(name, Array.isArray(value) ? value.join(', ') : value);
    // Its own origin comes from the configuration, not from what the client says about the host.
    const url = new URL(req.url?.startsWith('/') ? `http://server${req.url}` : 'http://server/');
    const body = withBody && req.method !== 'GET' && req.method !== 'HEAD';
    return new Request(url, { method: req.method ?? 'GET', headers, ...(body && { body: Readable.toWeb(req), duplex: 'half' }) } as RequestInit);
  }

  private address(req: IncomingMessage): string {
    const forwarded = this.o.trustProxy ? String(req.headers['x-forwarded-for'] ?? '').split(',').at(-1)?.trim() : '';
    return forwarded || (req.socket.remoteAddress ?? 'unknown');
  }

  private async answer(req: IncomingMessage, res: ServerResponse): Promise<void> {
    let response: Response;
    try {
      response = await this.fetch(this.toRequest(req, true), this.address(req));
    } catch (error) {
      response = errorResponse(error);
    }
    const body = new Uint8Array(await response.arrayBuffer());
    if (!req.complete) res.setHeader('connection', 'close');
    res.writeHead(response.status, Object.fromEntries(response.headers));
    // Whatever was not read of the request is not worth receiving.
    res.end(body, () => {
      if (!req.complete) req.destroy();
    });
  }

  private attachLive(http: Server): WebSocketServer {
    const wss = new WebSocketServer({ noServer: true, maxPayload: 1024 });
    http.on('upgrade', (req: IncomingMessage, socket: Duplex, head: Buffer) => {
      socket.on('error', () => socket.destroy());
      this.admitLive(this.toRequest(req, false), this.address(req)).then((admitted) => {
        if (admitted instanceof Response) {
          socket.end(`HTTP/1.1 ${admitted.status === 200 ? 400 : admitted.status} Refused\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
          return;
        }
        const { sockets } = this.entry(admitted.person);
        wss.handleUpgrade(req, socket, head, (ws) => {
          const own = [...sockets].filter(([, d]) => d === admitted.device);
          if (own.length >= SOCKETS_PER_DEVICE) own[0]![0].close(1013);
          sockets.set(ws, admitted.device);
          ws.on('message', (data) => {
            if (String(data) === 'ping') ws.send('pong');
          });
          ws.on('close', () => sockets.delete(ws));
          ws.on('error', () => ws.terminate());
        });
      }).catch(() => socket.destroy());
    });
    return wss;
  }
}
