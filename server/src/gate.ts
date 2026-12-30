import { ApiError } from './errors.ts';
import { first, hasTable, run } from './database.ts';
import type { Database } from './database.ts';
import { LIMITS } from '@wake/contract';

const DAY_MS = 86_400_000;

export interface SignupLimits {
  perAddressPerDay: number;
  /** Whoever has a /48 has 65,536 different /64. */
  perNetworkPerDay: number;
  perDay: number;
}

/** Failed codes. A try is reserved before looking and given back if it was good, so that simultaneous tries also count. */
export function reserveTry(fails: number[], now: number): number[] {
  const recent = fails.filter((t) => t > now - LIMITS.codeFailuresWindowMs);
  if (recent.length >= LIMITS.codeFailures) throw new ApiError('too_many_attempts', { retryMs: Math.min(...recent) + LIMITS.codeFailuresWindowMs - now });
  return [...recent, now];
}
export function returnTry(fails: number[], at: number): number[] {
  const index = fails.indexOf(at);
  return index < 0 ? fails : fails.toSpliced(index, 1);
}

/**
 * Limits by address, apart from the people. One object counts the new accounts and another, per address, the failed
 * codes. The names arrive already hidden (`Keys.hide`): an address is never stored as it is, and nothing outlives a day.
 */
export class Gate {
  private readonly db: Database;
  private readonly now: () => number;

  constructor(db: Database, now: () => number) {
    this.db = db;
    this.now = now;
  }

  private open(): void {
    if (hasTable(this.db, 'counts')) return;
    run(this.db, 'CREATE TABLE counts (day INTEGER NOT NULL, who TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY (day, who)) WITHOUT ROWID');
    run(this.db, 'CREATE TABLE fails (one INTEGER PRIMARY KEY, at TEXT NOT NULL)');
  }

  takeSignup(address: string, network: string, limits: SignupLimits): void {
    this.open();
    const now = this.now();
    const day = Math.floor(now / DAY_MS);
    const counters = [[address, limits.perAddressPerDay], [network, limits.perNetworkPerDay], ['total', limits.perDay]] as const;
    this.db.transaction(() => {
      // First only reading: whoever is refused does not spend written rows.
      for (const [key, limit] of counters) {
        const used = Number(first(this.db, 'SELECT n FROM counts WHERE day = ? AND who = ?', day, key)?.n ?? 0);
        if (used >= limit) throw new ApiError('rate_limited', { retryMs: (day + 1) * DAY_MS - now });
      }
      run(this.db, 'DELETE FROM counts WHERE day < ?', day);
      for (const [key] of counters) {
        run(this.db, 'INSERT INTO counts (day, who, n) VALUES (?, ?, 1) ON CONFLICT (day, who) DO UPDATE SET n = n + 1', day, key);
      }
    });
  }

  private fails(): number[] {
    return JSON.parse(String(first(this.db, 'SELECT at FROM fails WHERE one = 1')?.at ?? '[]')) as number[];
  }

  /** Returns the mark needed to give the try back. */
  reserveTry(): number {
    this.open();
    const now = this.now();
    run(this.db, 'INSERT OR REPLACE INTO fails (one, at) VALUES (1, ?)', JSON.stringify(reserveTry(this.fails(), now)));
    return now;
  }

  returnTry(at: number): void {
    this.open();
    run(this.db, 'INSERT OR REPLACE INTO fails (one, at) VALUES (1, ?)', JSON.stringify(returnTry(this.fails(), at)));
  }

  /** Everything here can be forgotten at this time. */
  static forgetAt(now: number): number {
    return (Math.floor(now / DAY_MS) + 1) * DAY_MS;
  }
}

/** What one customer has: an IPv4 address, or a whole /64 of IPv6. Counting single IPv6 addresses would limit nothing. */
export const home = (address: string): string => prefix(address, 4, 4);
/** What a small company or a rented server can have: a /24 or a /48. */
export const network = (address: string): string => prefix(address, 3, 3);

function prefix(address: string, bytes: number, words: number): string {
  const v4 = /^(?:::ffff:)?(\d+\.\d+\.\d+\.\d+)$/i.exec(address)?.[1];
  if (v4) return v4.split('.').slice(0, bytes).join('.');
  if (!address.includes(':')) return address;
  const [head = '', tail] = address.toLowerCase().split('::');
  const left = head ? head.split(':') : [];
  const right = tail ? tail.split(':') : [];
  const groups = tail === undefined ? left : [...left, ...Array<string>(Math.max(0, 8 - left.length - right.length)).fill('0'), ...right];
  return groups.slice(0, words).map((g) => g.replace(/^0+(?=.)/, '')).join(':');
}
