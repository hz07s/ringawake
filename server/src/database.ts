export type SqlValue = string | number | null | Uint8Array;
export type Row = Record<string, SqlValue>;

/**
 * The only thing the logic needs from SQLite. There is one database per person, in Cloudflare
 * (storage of the Durable Object) and at home (one file each), so no query can reach another person.
 */
export interface Database {
  /** Rows written since it was opened, which is what costs. */
  readonly written: number;
  query(sql: string, ...params: SqlValue[]): Iterable<Row>;
  /** All or nothing. `work` is synchronous, so nobody else gets in between. Never nested. */
  transaction<T>(work: () => T): T;
  /** Deletes everything, tables included. */
  destroy(): void | Promise<void>;
}

export function run(db: Database, sql: string, ...params: SqlValue[]): void {
  for (const _ of db.query(sql, ...params));
}

export function first(db: Database, sql: string, ...params: SqlValue[]): Row | undefined {
  // Read completely: an open cursor blocks the next write.
  return all(db, sql, ...params)[0];
}

export const all = (db: Database, sql: string, ...params: SqlValue[]): Row[] => [...db.query(sql, ...params)];

export const hasTable = (db: Database, name: string): boolean =>
  first(db, `SELECT 1 AS found FROM sqlite_master WHERE type = 'table' AND name = ?`, name) !== undefined;

/** Inserts or replaces a whole row by its primary key. The names come from the code, never from a request. */
export function put(db: Database, table: string, row: Row): void {
  const names = Object.keys(row);
  run(db, `INSERT OR REPLACE INTO ${table} (${names.join(', ')}) VALUES (${names.map(() => '?').join(', ')})`, ...Object.values(row));
}
