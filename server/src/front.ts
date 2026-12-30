/**
 * The entrance, the same in Cloudflare and in Node. It decides whether a request may pass and which person it belongs to,
 * without waking anybody for an invented token. Everything about permissions is decided next to the data, in `Person`.
 */
import * as c from '@wake/contract';
import { ERROR_CODES, LIMITS, matchRoute } from '@wake/contract';
import type { SessionOpened } from '@wake/contract';
import { ApiError, errorResponse, json } from './errors.ts';
import { home, network } from './gate.ts';
import type { NewSession } from './person.ts';
import { WEB_SESSION, parseBody, readBody, readSession, sessionCookie } from './requests.ts';
import { clean } from './rules.ts';
import { fingerprint, randomHex, randomText, sessionText } from './secrets.ts';
import type { Keys } from './secrets.ts';
import { newLoginSecret, readSecret } from './ticket.ts';
import type { TicketPort } from './ticket.ts';

/** Requests per minute. In Cloudflare they are the `ratelimits` of wrangler.jsonc, with the same numbers. */
export const PER_MINUTE = { address: 30, person: 60 } as const;
/** Approximate and free: it neither wakes an object nor writes a row. False = too fast. */
export type Brake = (kind: keyof typeof PER_MINUTE, key: string) => Promise<boolean>;

export interface FrontConfig {
  /** Pages that may use the server, besides its own. Android does not send `Origin`. */
  allowedOrigins: readonly string[];
  signup: 'open' | 'closed';
}

export interface FrontPorts {
  address: string;
  now(): number;
  keys: Keys;
  brake: Brake;
  gate: {
    takeSignup(address: string, network: string): Promise<void>;
    reserveTry(address: string): Promise<number>;
    returnTry(address: string, at: number): Promise<void>;
  };
  ticket(name: string): TicketPort;
  createPerson(person: string, name: string, session: NewSession): Promise<void>;
  openSession(person: string, session: NewSession): Promise<void>;
  forward(person: string, request: Request): Promise<Response>;
}

export async function handleFront(request: Request, config: FrontConfig, ports: FrontPorts): Promise<Response> {
  try {
    const url = new URL(request.url);
    const origin = request.headers.get('origin');
    // Without CORS headers no other page can read an answer; refusing here also stops requests and WebSockets that do not need them.
    if (origin !== null && origin !== url.origin && !config.allowedOrigins.includes(origin)) throw new ApiError('forbidden');
    const match = matchRoute(request.method, url.pathname);
    if (!match) throw new ApiError('not_found');
    if (Number(request.headers.get('content-length') ?? 0) > LIMITS.bodyBytes) throw new ApiError('too_large');

    if (match.route.auth === 'none') {
      // Whoever waits for the approval asks every 2 seconds, which alone is the whole limit by address: it counts apart.
      const free = match.name === 'claimLogin' ? ports.brake('person', `login ${home(ports.address)}`) : ports.brake('address', home(ports.address));
      if (!(await free)) throw new ApiError('rate_limited', { retryMs: 60_000 });
      return await OPEN[match.name as keyof typeof OPEN](await readBody(request), config, ports);
    }
    const session = readSession(request);
    if (!session || !(await ports.keys.made(session))) throw new ApiError('unauthorized');
    // The browser adds the cookie by itself, so the page that asks must show who it is (S36).
    if (session.cookie && origin === null && (request.method !== 'GET' || match.name === 'live')) throw new ApiError('forbidden');
    if (!(await ports.brake('person', session.person))) throw new ApiError('rate_limited', { retryMs: 60_000 });
    if (match.name !== 'seeInvite' && match.name !== 'acceptInvite') return await ports.forward(session.person, request);

    // Failed codes also count by address: one person can open several accounts (S12).
    const address = await ports.keys.hide('address', home(ports.address));
    const at = await ports.gate.reserveTry(address);
    let failed = false;
    try {
      const response = await ports.forward(session.person, request);
      failed = response.status === ERROR_CODES.invalid_code;
      return response;
    } finally {
      if (!failed) await ports.gate.returnTry(address, at);
    }
  } catch (error) {
    return errorResponse(error);
  }
}

type Open = (body: Uint8Array, config: FrontConfig, ports: FrontPorts) => Promise<Response>;
type NewDevice = Pick<NewSession, 'label' | 'zone'> & ({ kind: 'android'; approval_key: string | null; push: c.Push | null } | { kind: 'web' });

async function open(person: string, o: NewDevice, ports: FrontPorts, cookieMs: number, enter: (session: NewSession) => Promise<void>): Promise<{ opened: SessionOpened; headers: Record<string, string> }> {
  const device = randomHex(8);
  const secret = await ports.keys.issue(person, device);
  const android = o.kind === 'android';
  await enter({
    device, secretHash: await fingerprint(secret), kind: o.kind, label: o.label, zone: o.zone, approval_key: android ? o.approval_key : null, push: android ? o.push : null,
  });
  const session = { person, device, secret };
  return {
    // The web never sees its token: a script in the page could not steal it either.
    opened: { person, device, token: android ? sessionText(session) : null, server_time: ports.now() },
    headers: android ? {} : { 'set-cookie': sessionCookie(session, cookieMs) },
  };
}

const OPEN = {
  createPerson: async (body, config, ports) => {
    const o = parseBody(c.CreatePerson, body);
    if (config.signup !== 'open') throw new ApiError('signup_closed');
    if (clean(o.name) === '') throw new ApiError('bad_request');
    await ports.gate.takeSignup(await ports.keys.hide('address', home(ports.address)), await ports.keys.hide('address', `network ${network(ports.address)}`));
    const person = randomHex(16);
    const { opened, headers } = await open(person, o, ports, WEB_SESSION.alone.idle, (session) => ports.createPerson(person, o.name, session));
    return json(opened, 201, headers);
  },
  startLogin: async (body, _config, ports) => {
    const { kind, label } = parseBody(c.StartLogin, body);
    const [code, claim, expires] = [newLoginSecret(), randomText(24), ports.now() + LIMITS.loginMs];
    await ports.ticket(await ports.keys.hide('code', code)).write({ kind: 'login', device: kind, label: clean(label), claim, person: null, expires_at: expires });
    return json({ code, claim, expires_at: expires }, 201);
  },
  claimLogin: async (body, _config, ports) => {
    const o = parseBody(c.ClaimLogin, body);
    const secret = readSecret(o.code);
    if (secret?.kind === 'friend') throw new ApiError('wrong_code_kind');
    const found = secret && (await ports.ticket(await ports.keys.hide('code', secret.key)).claim(o.claim, o.kind));
    if (!found) throw new ApiError('invalid_code');
    const { person } = found;
    if (person === null) return json({ status: 'waiting' });
    const { opened, headers } = await open(person, o, ports, WEB_SESSION.withPhone.idle, (session) => ports.openSession(person, session));
    return json({ status: 'opened', session: opened }, 201, headers);
  },
} satisfies Record<string, Open>;
