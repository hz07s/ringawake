import { ERROR_CODES } from '@wake/contract';
import type { ErrorCode } from '@wake/contract';

/** The only errors a client sees. Any other becomes `internal`, without details. */
export class ApiError extends Error {
  readonly code: ErrorCode;
  readonly headers: Record<string, string>;
  readonly extra: Record<string, unknown>;
  constructor(code: ErrorCode, options: { retryMs?: number; extra?: Record<string, unknown> } = {}) {
    super(code);
    this.code = code;
    this.headers = options.retryMs === undefined ? {} : { 'retry-after': String(Math.max(1, Math.ceil(options.retryMs / 1000))) };
    this.extra = options.extra ?? {};
  }
}

export function errorResponse(error: unknown): Response {
  const known = error instanceof ApiError ? error : new ApiError('internal');
  if (known !== error) logFailure('request', error);
  return json({ error: known.code, ...known.extra }, ERROR_CODES[known.code], known.headers);
}

/** Only the kind of failure: the messages of SQLite and of the parser can carry pieces of what was sent (S41). */
export function logFailure(where: 'request' | 'timer' | 'delivery' | 'push', error: unknown): void {
  console.error(`Failure in ${where}:`, error instanceof Error ? error.name : typeof error);
}

export function json(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', ...headers },
  });
}
