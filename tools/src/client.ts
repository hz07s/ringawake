/** Client of the API for the tools and the tests. It adds nothing: it only knows the routes, the session and how to approve. */
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import type { KeyObject } from 'node:crypto';
import { ROUTES } from '@wake/contract';
import type { RouteName, SessionOpened, Snapshot } from '@wake/contract';

export type Fetch = (url: string, init: RequestInit) => Promise<Response>;

export class Refusal extends Error {
  readonly status: number;
  readonly code: string;
  readonly body: Record<string, unknown>;
  constructor(status: number, body: Record<string, unknown>) {
    super(`${status} ${String(body.error)}`);
    this.status = status;
    this.code = String(body.error);
    this.body = body;
  }
}

/** The key that Android Keystore would only use after a fingerprint or PIN. Node signs in DER, like Java. */
export class ApprovalKey {
  private readonly key: KeyObject;
  readonly publicKey: string;
  constructor() {
    const pair = generateKeyPairSync('ec', { namedCurve: 'P-256' });
    this.key = pair.privateKey;
    this.publicKey = pair.publicKey.export({ format: 'der', type: 'spki' }).toString('base64');
  }
  sign(o: { method: string; path: string; person: string; device: string; nonce: string; body: string }): string {
    const message = ['wake/approval/1', o.method, o.path, o.person, o.device, o.nonce, createHash('sha256').update(o.body).digest('hex')].join('\n');
    return `${o.nonce}.${sign('sha256', Buffer.from(message), this.key).toString('base64url')}`;
  }
}

export interface CallOptions {
  params?: Record<string, string>;
  search?: string;
  body?: unknown;
  /** With fingerprint or PIN. */
  approve?: boolean;
  headers?: Record<string, string>;
}

export class Client {
  readonly server: string;
  readonly fetch: Fetch;
  /** Of the page, for the web. */
  readonly origin: string | null;
  readonly key = new ApprovalKey();
  person = '';
  device = '';
  token: string | null = null;
  cookie: string | null = null;

  constructor(o: { server: string; fetch?: Fetch; origin?: string }) {
    this.server = o.server;
    this.fetch = o.fetch ?? ((url, init) => fetch(url, init));
    this.origin = o.origin ?? null;
  }

  enter(session: SessionOpened): void {
    this.person = session.person;
    this.device = session.device;
    this.token = session.token;
  }

  async raw(name: RouteName, o: CallOptions = {}): Promise<Response> {
    const route = ROUTES[name];
    const path = route.path.replace(/:(\w+)/g, (_, key: string) => o.params![key]!);
    const text = o.body === undefined ? '' : JSON.stringify(o.body);
    const headers: Record<string, string> = { ...(text && { 'content-type': 'application/json' }), ...o.headers };
    if (this.token) headers.authorization = `Bearer ${this.token}`;
    if (this.cookie) headers.cookie = this.cookie;
    if (this.origin) headers.origin = this.origin;
    if (o.approve) {
      const { nonce } = await this.call<{ nonce: string }>('startApproval');
      headers['x-approval'] = this.key.sign({ method: route.method, path, person: this.person, device: this.device, nonce, body: text });
    }
    const response = await this.fetch(this.server + path + (o.search ?? ''), { method: route.method, headers, ...(text && { body: text }) });
    const set = response.headers.get('set-cookie');
    if (set) this.cookie = /Max-Age=0/.test(set) ? null : set.split(';')[0]!;
    return response;
  }

  async call<T = unknown>(name: RouteName, o: CallOptions = {}): Promise<T> {
    const response = await this.raw(name, o);
    const body = (await response.json()) as Record<string, unknown>;
    if (!response.ok) throw new Refusal(response.status, body);
    return body as T;
  }

  sync = (applied?: number): Promise<Snapshot> => this.call<Snapshot>('sync', applied === undefined ? {} : { search: `?applied=${applied}` });
}
