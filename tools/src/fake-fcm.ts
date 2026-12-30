/**
 * Stands for FCM HTTP v1: it takes the very same request (docs of `projects.messages:send`) and hands the message to the
 * phone when the phone asks. It can lose, delay, repeat and disorder. It does NOT imitate the permission that a real
 * urgent message gives to start a service: that is only seen on a real phone.
 */
import { generateKeyPairSync, randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import type { Server } from 'node:http';

export interface Trouble {
  /** Probability of losing a message, from 0 to 1. */
  lose: number;
  repeat: number;
  /** Each copy takes a random time between both, so they also arrive in disorder. */
  delayMs: [number, number];
  /** Probability that an urgent message arrives as normal (`getPriority()` < `getOriginalPriority()`). */
  degrade: number;
}
export const NO_TROUBLE: Trouble = { lose: 0, repeat: 0, delayMs: [0, 0], degrade: 0 };

export interface FakeMessage {
  message_id: string;
  data: Record<string, string>;
  original_priority: 'HIGH' | 'NORMAL';
  priority: 'HIGH' | 'NORMAL';
  sent_at: number;
}
interface Waiting extends FakeMessage { to: string; from_time: number; until: number }

export class FakeFcm {
  trouble: Trouble;
  readonly received: { to: string; data: Record<string, string>; ttlMs: number; raw: unknown }[] = [];
  readonly gone = new Set<string>();
  private readonly random: () => number;
  private readonly now: () => number;
  private readonly tokens = new Set<string>();
  private waiting: Waiting[] = [];
  private listeners: (() => void)[] = [];

  constructor(o: { trouble?: Trouble; random?: () => number; now?: () => number } = {}) {
    this.trouble = o.trouble ?? NO_TROUBLE;
    this.random = o.random ?? Math.random;
    this.now = o.now ?? Date.now;
  }

  /** The door without HTTP. */
  accept(to: string, data: Record<string, string>, ttlMs: number, urgent: boolean, raw: unknown = null): 'accepted' | 'unregistered' {
    if (this.gone.has(to)) return 'unregistered';
    this.received.push({ to, data, ttlMs, raw });
    const { lose, repeat, delayMs: [least, most], degrade } = this.trouble;
    if (this.random() < lose) return 'accepted';
    const now = this.now();
    for (let copy = this.random() < repeat ? 2 : 1; copy > 0; copy--) {
      const original = urgent ? 'HIGH' : 'NORMAL';
      this.waiting.push({
        to, message_id: randomUUID(), data, original_priority: original, priority: this.random() < degrade ? 'NORMAL' : original,
        sent_at: now, from_time: Math.ceil(now + least + this.random() * (most - least)), until: now + Math.max(ttlMs, 1),
      });
    }
    for (const wake of this.listeners.splice(0)) wake();
    return 'accepted';
  }

  /** What has already arrived to this phone. Each copy is handed out once. */
  take(to: string): FakeMessage[] {
    const now = this.now();
    this.waiting = this.waiting.filter((m) => now < m.until);
    const ready = this.waiting.filter((m) => m.to === to && m.from_time <= now);
    this.waiting = this.waiting.filter((m) => !ready.includes(m));
    return ready.sort((a, b) => a.from_time - b.from_time).map(({ to: _to, from_time: _from, until: _until, ...m }) => m);
  }

  /** The next time at which something arrives to anyone. What already waits for a phone without a network does not count. */
  next(): number {
    const now = this.now();
    return Math.min(Infinity, ...this.waiting.map((m) => m.from_time).filter((t) => t > now));
  }

  /** With the same requests as Google. `/devices/<id>/messages?wait=25` is ours: the debug version of the app asks there. */
  async handle(request: Request): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === 'POST' && url.pathname === '/token') {
      const assertion = new URLSearchParams(await request.text()).get('assertion') ?? '';
      if (assertion.split('.').length !== 3) return Response.json({ error: 'invalid_grant' }, { status: 400 });
      const token = randomUUID();
      this.tokens.add(token);
      return Response.json({ access_token: token, expires_in: 3600, token_type: 'Bearer' });
    }
    if (request.method === 'POST' && /^\/v1\/projects\/[^/]+\/messages:send$/.test(url.pathname)) {
      if (!this.tokens.has((request.headers.get('authorization') ?? '').replace('Bearer ', ''))) return failure(401, 'UNAUTHENTICATED');
      const { message } = (await request.json()) as { message?: { fid?: string; token?: string; data?: Record<string, unknown>; android?: { priority?: string; ttl?: string } } };
      const to = message?.fid ?? message?.token;
      const data = message?.data;
      const seconds = /^(\d+(?:\.\d+)?)s$/.exec(message?.android?.ttl ?? '2419200s')?.[1];
      const reserved = Object.keys(data ?? {}).some((k) => k === 'from' || k === 'message_type' || k.startsWith('google.') || k.startsWith('gcm.notification.'));
      if (!to || !data || seconds === undefined || Number(seconds) > 2_419_200 || reserved || Object.values(data).some((v) => typeof v !== 'string') || JSON.stringify(data).length > 4096) return failure(400, 'INVALID_ARGUMENT');
      if (this.accept(to, data as Record<string, string>, Number(seconds) * 1000, message?.android?.priority === 'HIGH', message) === 'unregistered') return failure(404, 'UNREGISTERED');
      return Response.json({ name: `projects/fake/messages/${randomUUID()}` });
    }
    const device = /^\/devices\/([^/]+)\/messages$/.exec(url.pathname)?.[1];
    if (request.method === 'GET' && device) {
      const until = Date.now() + Math.min(Number(url.searchParams.get('wait') ?? 0), 55) * 1000;
      for (;;) {
        const messages = this.take(decodeURIComponent(device));
        const left = until - Date.now();
        if (messages.length > 0 || left <= 0 || request.signal.aborted) return Response.json({ messages });
        await this.arrival(Math.min(left, Math.max(20, this.next() - this.now())));
      }
    }
    if (request.method === 'PUT' && url.pathname === '/trouble') {
      this.trouble = { ...NO_TROUBLE, ...((await request.json()) as Partial<Trouble>) };
      return Response.json(this.trouble);
    }
    return failure(404, 'NOT_FOUND');
  }

  private arrival(ms: number): Promise<void> {
    return new Promise((resolve) => {
      const timer = setTimeout(done, ms);
      function done(): void {
        clearTimeout(timer);
        resolve();
      }
      this.listeners.push(done);
    });
  }

  async listen(port: number, host = '127.0.0.1'): Promise<{ url: string; close(): Promise<void> }> {
    const http: Server = createServer((req, res) => {
      void (async () => {
        const chunks: Buffer[] = [];
        for await (const chunk of req) chunks.push(chunk as Buffer);
        const gone = new AbortController();
        res.on('close', () => gone.abort());
        const body = Buffer.concat(chunks);
        const response = await this.handle(new Request(`http://fake${req.url}`, {
          method: req.method!, headers: req.headers as Record<string, string>, signal: gone.signal, ...(body.length > 0 && { body }),
        }));
        res.writeHead(response.status, { 'content-type': 'application/json' }).end(await response.text());
      })().catch(() => res.writeHead(500).end());
    });
    await new Promise<void>((resolve, reject) => {
      http.once('error', reject);
      http.listen(port, host, resolve);
    });
    const { port: used } = http.address() as { port: number };
    return {
      url: `http://${host}:${used}`,
      close: () => new Promise((resolve) => {
        http.close(() => resolve());
        http.closeAllConnections();
      }),
    };
  }
}

const failure = (status: number, code: string): Response =>
  Response.json({ error: { code: status, status: code, details: [{ '@type': 'type.googleapis.com/google.firebase.fcm.v1.FcmError', errorCode: code }] } }, { status });

/** An account that only exists while this process runs. */
export function fakeServiceAccount(fcmUrl: string): string {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  return JSON.stringify({
    type: 'service_account', project_id: 'fake', client_email: 'fake@fake.iam.gserviceaccount.com', token_uri: `${fcmUrl}/token`,
    private_key: privateKey.export({ format: 'pem', type: 'pkcs8' }),
  });
}
