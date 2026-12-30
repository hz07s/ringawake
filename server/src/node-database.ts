import { DatabaseSync } from 'node:sqlite';
import { rmSync } from 'node:fs';
import type { Database, Row, SqlValue } from './database.ts';

/** A file, or `:memory:` in the tests. */
export class NodeDatabase implements Database {
  private db: DatabaseSync;
  private readonly path: string;
  /** Rows written since it was opened: what Cloudflare charges for. */
  written = 0;

  constructor(path: string) {
    this.path = path;
    this.db = NodeDatabase.open(path);
  }

  private static open(path: string): DatabaseSync {
    const db = new DatabaseSync(path);
    // FULL: what was answered to someone must survive a power cut.
    if (path !== ':memory:') db.exec('PRAGMA journal_mode = WAL; PRAGMA synchronous = FULL;');
    return db;
  }

  query(sql: string, ...params: SqlValue[]): Iterable<Row> {
    const statement = this.db.prepare(sql);
    if (statement.columns().length > 0) return statement.all(...params) as Row[];
    this.written += /^\s*(INSERT|UPDATE|DELETE)/i.test(sql) ? Number(statement.run(...params).changes) : (statement.run(...params), 0);
    return [];
  }

  transaction<T>(work: () => T): T {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      const result = work();
      this.db.exec('COMMIT');
      return result;
    } catch (error) {
      this.db.exec('ROLLBACK');
      throw error;
    }
  }

  close(): void {
    if (this.db.isOpen) this.db.close();
  }

  destroy(): void {
    this.close();
    if (this.path !== ':memory:') for (const suffix of ['', '-wal', '-shm']) rmSync(this.path + suffix, { force: true });
    // As in Cloudflare, it can still be asked, and it is empty. Without a file, because nobody will use that name again.
    this.db = NodeDatabase.open(':memory:');
  }
}
