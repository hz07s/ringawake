import { first, hasTable, run } from './database.ts';
import type { Database } from './database.ts';
import { randomText, sameText } from './secrets.ts';

export type TicketData =
  /** Leads to an invitation. Whether it is still valid is decided by the person who made it, for its three secrets at once. */
  | { kind: 'friend'; person: string; invite: string }
  /** A device that wants to enter an account. `person` is written by the phone that approves. */
  | { kind: 'login'; device: 'web' | 'android'; label: string; claim: string; person: string | null };
export type StoredTicket = TicketData & { expires_at: number };

/** What a code leads to. Each one lives in its own object, named with the hidden code: the code itself is not stored. */
export class Ticket {
  private readonly db: Database;
  private readonly now: () => number;

  constructor(db: Database, now: () => number) {
    this.db = db;
    this.now = now;
  }

  write(ticket: StoredTicket): void {
    if (!hasTable(this.db, 'ticket')) run(this.db, 'CREATE TABLE ticket (one INTEGER PRIMARY KEY, data TEXT NOT NULL)');
    run(this.db, 'INSERT OR REPLACE INTO ticket (one, data) VALUES (1, ?)', JSON.stringify(ticket));
  }

  read(): StoredTicket | null {
    if (!hasTable(this.db, 'ticket')) return null;
    const row = first(this.db, 'SELECT data FROM ticket WHERE one = 1');
    const ticket = row ? (JSON.parse(String(row.data)) as StoredTicket) : null;
    return ticket && this.now() < ticket.expires_at ? ticket : null;
  }

  /** Only once: a second phone cannot take over a login that is already approved. */
  approve(person: string): boolean {
    const ticket = this.read();
    if (ticket?.kind !== 'login' || ticket.person !== null) return false;
    this.write({ ...ticket, person });
    return true;
  }

  /** The device that asked, and only that one, collects the approval, and only once. */
  claim(claim: string, device: 'web' | 'android'): { person: string | null } | null {
    const ticket = this.read();
    if (ticket?.kind !== 'login' || ticket.device !== device || !sameText(ticket.claim, claim)) return null;
    if (ticket.person !== null) run(this.db, 'DELETE FROM ticket');
    return { person: ticket.person };
  }
}

export interface TicketPort {
  write(ticket: StoredTicket): Promise<void>;
  read(): Promise<StoredTicket | null>;
  approve(person: string): Promise<boolean>;
  claim(claim: string, device: 'web' | 'android'): Promise<{ person: string | null } | null>;
}

/** Crockford: 32 symbols without I, L, O and U. */
const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

export function newCode(): string {
  const text = Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => ALPHABET[b % 32]).join('');
  return `${text.slice(0, 4)}-${text.slice(4)}`;
}
export const newFriendSecret = (): string => `f_${randomText(16)}`;
export const newLoginSecret = (): string => `d_${randomText(16)}`;

/** Friends and own devices have codes that look different, so that one cannot pass for the other (S13). */
export function readSecret(text: string): { kind: 'friend' | 'login'; key: string } | null {
  const trimmed = text.trim();
  if (/^f_[A-Za-z0-9_-]{22}$/.test(trimmed)) return { kind: 'friend', key: trimmed };
  if (/^d_[A-Za-z0-9_-]{22}$/.test(trimmed)) return { kind: 'login', key: trimmed };
  const typed = trimmed.toUpperCase().replace(/[\s_-]/g, '').replaceAll('O', '0').replace(/[IL]/g, '1');
  return /^[0-9A-HJKMNP-TV-Z]{8}$/.test(typed) ? { kind: 'friend', key: typed } : null;
}
