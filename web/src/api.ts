/** The API, only through the contract: its routes, its schemas and its errors. */
import { ApiError, ROUTES } from '@wake/contract';
import type { ErrorCode, Outgoing, RouteName } from '@wake/contract';
import type { z } from 'zod';

type Answer<N extends RouteName> = z.infer<(typeof ROUTES)[N]['answer']>;
type Body<N extends RouteName> = (typeof ROUTES)[N] extends { body: infer B extends z.ZodType } ? z.input<B> : undefined;

/** `network`: nothing is known about what happened. `unreadable`: the server speaks another version. */
export class Failure extends Error {
  readonly code: ErrorCode | 'network' | 'unreadable';
  readonly seconds: number | null;
  readonly alarm: Outgoing | null;
  constructor(code: Failure['code'], seconds: number | null = null, alarm: Outgoing | null = null) {
    super(code);
    this.code = code;
    this.seconds = seconds;
    this.alarm = alarm;
  }
}
export const failureOf = (error: unknown): Failure => (error instanceof Failure ? error : new Failure('unreadable'));

const TIMEOUT_MS = 15_000;

export async function call<N extends RouteName>(name: N, o: { params?: Record<string, string>; body?: Body<N> } = {}): Promise<Answer<N>> {
  const route = ROUTES[name];
  const path = route.path.replace(/:(\w+)/g, (_, key: string) => encodeURIComponent(o.params?.[key] ?? ''));
  let response: Response;
  let body: unknown;
  try {
    response = await fetch(path, {
      method: route.method, credentials: 'same-origin', cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(TIMEOUT_MS),
      ...(o.body !== undefined && { body: JSON.stringify(o.body), headers: { 'content-type': 'application/json' } }),
    });
    // A gateway that cannot reach the server answers something that is not JSON.
    body = await response.json();
  } catch {
    throw new Failure('network');
  }
  if (!response.ok) {
    const refusal = ApiError.safeParse(body);
    if (!refusal.success) throw new Failure(response.status >= 500 ? 'network' : 'unreadable');
    const seconds = Number(response.headers.get('retry-after') ?? NaN);
    throw new Failure(refusal.data.error, Number.isFinite(seconds) ? seconds : null, refusal.data.alarm ?? null);
  }
  const answer = route.answer.safeParse(body);
  if (!answer.success) throw new Failure('unreadable');
  return answer.data as Answer<N>;
}
