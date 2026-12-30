import type { Push, PushMessage } from '@wake/contract';
import { toBase64Url, utf8 } from './bytes.ts';

/**
 * `accepted` only means that Google took it: it proves nothing about the phone.
 * `unregistered`: the app is gone from there. `retry`: it can work later. `failed`: it will not.
 */
export type PushResult = 'accepted' | 'unregistered' | 'retry' | 'failed';

export interface PushRequest {
  target: Push;
  data: PushMessage;
  ttlMs: number;
  urgent: boolean;
}

/** The only door to FCM (D4). It never throws. */
export interface PushSender {
  send(request: PushRequest): Promise<PushResult>;
}

export interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri: string;
}

export function readServiceAccount(text: string): ServiceAccount {
  const data = JSON.parse(text) as Partial<ServiceAccount>;
  for (const key of ['project_id', 'client_email', 'private_key', 'token_uri'] as const) {
    if (typeof data[key] !== 'string') throw new Error(`FCM_SERVICE_ACCOUNT lacks ${key}`);
  }
  return data as ServiceAccount;
}

const SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';
/** FCM refuses the whole message if it asks for more than 4 weeks, and an alarm can be 60 days ahead. */
const LONGEST_TTL_S = 28 * 86_400;
const TIMEOUT_MS = 10_000;

/** FCM HTTP v1. Without `collapse_key`: messages that collapse have a tighter limit. */
export class FcmV1Sender implements PushSender {
  private readonly account: ServiceAccount;
  private readonly now: () => number;
  private readonly endpoint: string;
  private readonly fetch: typeof fetch;
  private token: { value: string; until: number } | null = null;
  private asking: Promise<string> | null = null;

  constructor(account: ServiceAccount, options: { now: () => number; endpoint?: string; fetch?: typeof fetch }) {
    this.account = account;
    this.now = options.now;
    this.endpoint = options.endpoint ?? 'https://fcm.googleapis.com';
    this.fetch = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
  }

  async send({ target, data, ttlMs, urgent }: PushRequest): Promise<PushResult> {
    try {
      const response = await this.fetch(`${this.endpoint}/v1/projects/${this.account.project_id}/messages:send`, {
        method: 'POST',
        headers: { authorization: `Bearer ${await this.accessToken()}`, 'content-type': 'application/json' },
        body: JSON.stringify({
          message: {
            [target.kind]: target.id,
            data,
            android: { priority: urgent ? 'HIGH' : 'NORMAL', ttl: `${Math.min(LONGEST_TTL_S, Math.max(0, Math.floor(ttlMs / 1000)))}s`, direct_boot_ok: true },
          },
        }),
        signal: AbortSignal.timeout(TIMEOUT_MS),
      });
      if (response.ok) {
        await response.body?.cancel();
        return 'accepted';
      }
      const text = await response.text();
      if (response.status === 401) this.token = null;
      if (/UNREGISTERED/.test(text)) return 'unregistered';
      return response.status === 401 || response.status === 429 || response.status >= 500 ? 'retry' : 'failed';
    } catch {
      return 'retry';
    }
  }

  private async accessToken(): Promise<string> {
    if (this.token && this.now() < this.token.until) return this.token.value;
    if (!this.asking) {
      const mine = this.askToken().finally(() => { if (this.asking === mine) this.asking = null; });
      this.asking = mine;
      return mine;
    }
    // In Cloudflare many objects share this one, and whoever asked can be shut down in the middle: nobody may wait forever for another.
    const shared = this.asking;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const tired = new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Error('No access token')), TIMEOUT_MS); });
    try {
      return await Promise.race([shared, tired]);
    } catch (error) {
      if (this.asking === shared) this.asking = null;
      throw error;
    } finally {
      clearTimeout(timer);
    }
  }

  private async askToken(): Promise<string> {
    const seconds = Math.floor(this.now() / 1000);
    const part = (value: unknown) => toBase64Url(utf8(JSON.stringify(value)));
    const { client_email: email, token_uri: uri } = this.account;
    const unsigned = `${part({ alg: 'RS256', typ: 'JWT' })}.${part({ iss: email, scope: SCOPE, aud: uri, iat: seconds, exp: seconds + 3600 })}`;
    const der = Uint8Array.from(atob(this.account.private_key.replace(/-----[^-]+-----|\s/g, '')), (c) => c.charCodeAt(0));
    const key = await crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
    const signature = new Uint8Array(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, utf8(unsigned)));
    const response = await this.fetch(uri, {
      method: 'POST',
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${unsigned}.${toBase64Url(signature)}` }),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    if (!response.ok) throw new Error('No access token');
    const { access_token: value, expires_in: life } = (await response.json()) as { access_token: string; expires_in: number };
    this.token = { value, until: this.now() + (life - 300) * 1000 };
    return value;
  }
}

/** Keeps what it is given. For the tests, and for a server without a Firebase project: nobody is told that it was delivered. */
export class MemoryPushSender implements PushSender {
  readonly sent: PushRequest[] = [];
  answer: PushResult | ((request: PushRequest) => PushResult) = 'accepted';
  onSend: ((request: PushRequest) => void) | null = null;

  async send(request: PushRequest): Promise<PushResult> {
    const result = typeof this.answer === 'function' ? this.answer(request) : this.answer;
    this.sent.push(request);
    if (result === 'accepted') this.onSend?.(request);
    return result;
  }
}
