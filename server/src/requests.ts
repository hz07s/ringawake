/** Requests that both ends of the server share: reading, sessions and the cookie of the web. */
import { LIMITS } from '@wake/contract';
import { fromUtf8 } from './bytes.ts';
import { ApiError } from './errors.ts';
import { parseSession, sessionText } from './secrets.ts';
import type { Session } from './secrets.ts';

const HOUR = 3_600_000;
/** The web of someone who has a phone can be opened again with it: short. Without a phone there is no other way back yet: long. */
export const WEB_SESSION = { withPhone: { idle: 12 * HOUR, total: 7 * 24 * HOUR }, alone: { idle: 90 * 24 * HOUR, total: Infinity } };

/** `__Host-`: only over HTTPS (or localhost), for this exact host and for every path. */
const COOKIE = '__Host-wake';

/** `Strict`: no other page can make the browser send it. */
export const sessionCookie = (session: Session, maxAgeMs: number): string =>
  `${COOKIE}=${sessionText(session)}; Path=/; Max-Age=${Math.floor(maxAgeMs / 1000)}; Secure; HttpOnly; SameSite=Strict`;
export const NO_COOKIE = `${COOKIE}=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Strict`;

export function readSession(request: Request): (Session & { cookie: boolean }) | null {
  const bearer = /^Bearer (\S+)$/i.exec(request.headers.get('authorization') ?? '')?.[1];
  const cookie = (request.headers.get('cookie') ?? '').split(';').map((c) => c.trim()).find((c) => c.startsWith(`${COOKIE}=`))?.slice(COOKIE.length + 1);
  const session = parseSession(bearer ?? cookie);
  return session && { ...session, cookie: bearer === undefined };
}

/** Counts while reading: `content-length` can be missing or false. */
export async function readBody(request: Request): Promise<Uint8Array> {
  if (Number(request.headers.get('content-length') ?? 0) > LIMITS.bodyBytes) throw new ApiError('too_large');
  const chunks: Uint8Array[] = [];
  let size = 0;
  if (request.body) {
    const reader = request.body.getReader();
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > LIMITS.bodyBytes) {
        await reader.cancel().catch(() => {});
        throw new ApiError('too_large');
      }
      chunks.push(value);
    }
  }
  const body = new Uint8Array(size);
  let at = 0;
  for (const chunk of chunks) {
    body.set(chunk, at);
    at += chunk.length;
  }
  return body;
}

export function parseBody<T>(schema: { safeParse(data: unknown): { success: true; data: T } | { success: false } }, body: Uint8Array): T {
  let data: unknown;
  try {
    data = JSON.parse(fromUtf8(body));
  } catch {
    throw new ApiError('bad_request');
  }
  const parsed = schema.safeParse(data);
  if (!parsed.success) throw new ApiError('bad_request');
  return parsed.data;
}
