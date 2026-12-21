// The vault: every saved notification, in one SQLite file in the app's data folder.
import { DatabaseSync } from 'node:sqlite';

export class Vault {
  constructor(file) {
    this.db = new DatabaseSync(file);
    this.db.exec(`
      PRAGMA journal_mode = WAL;
      CREATE TABLE IF NOT EXISTS notes (
        id       INTEGER PRIMARY KEY,
        key      TEXT UNIQUE NOT NULL,   -- source-specific id, so a notification is saved once
        app_id   TEXT NOT NULL,
        app_name TEXT NOT NULL,
        title    TEXT NOT NULL DEFAULT '',
        body     TEXT NOT NULL DEFAULT '',
        time     INTEGER NOT NULL        -- ms since epoch
      );
      CREATE INDEX IF NOT EXISTS notes_time ON notes(time DESC);
      CREATE INDEX IF NOT EXISTS notes_app ON notes(app_id);
      -- What the user deleted. Windows keeps a toast in Notification Center until it's dismissed
      -- there, so without these a deleted entry would simply be saved again on the next poll.
      CREATE TABLE IF NOT EXISTS deleted (key TEXT PRIMARY KEY, at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS cutoff (app_id TEXT PRIMARY KEY, time INTEGER NOT NULL); -- '' = all apps
    `);
    this.insertStmt = this.db.prepare(
      'INSERT OR IGNORE INTO notes (key, app_id, app_name, title, body, time) VALUES (?, ?, ?, ?, ?, ?)');
    this.hasStmt = this.db.prepare('SELECT 1 FROM notes WHERE key = ?');
  }

  has(key) { return !!this.hasStmt.get(key); }

  /** Returns the saved row, or null if it was already there. */
  add(n) {
    if (this.db.prepare('SELECT 1 FROM deleted WHERE key = ?').get(n.key)) return null;
    const cut = this.db.prepare("SELECT MAX(time) t FROM cutoff WHERE app_id IN ('', ?)").get(n.appId).t;
    if (cut != null && n.time <= cut) return null;
    const r = this.insertStmt.run(n.key, n.appId, n.appName || n.appId, n.title || '', n.body || '', n.time);
    if (!r.changes) return null;
    return { id: Number(r.lastInsertRowid), key: n.key, app_id: n.appId, app_name: n.appName || n.appId,
      title: n.title || '', body: n.body || '', time: n.time };
  }

  list({ query = '', appId = null, limit = 300, before = null } = {}) {
    const where = [], args = [];
    if (appId) { where.push('app_id = ?'); args.push(appId); }
    if (before) { where.push('time < ?'); args.push(before); }
    for (const word of query.trim().split(/\s+/).filter(Boolean)) {
      where.push("(title LIKE ? ESCAPE '\\' OR body LIKE ? ESCAPE '\\' OR app_name LIKE ? ESCAPE '\\')");
      const like = '%' + word.replace(/[\\%_]/g, (c) => '\\' + c) + '%';
      args.push(like, like, like);
    }
    const sql = `SELECT * FROM notes ${where.length ? 'WHERE ' + where.join(' AND ') : ''}
                 ORDER BY time DESC, id DESC LIMIT ?`;
    return this.db.prepare(sql).all(...args, limit).map(plain);
  }

  apps() {
    return this.db.prepare(`SELECT app_id, MAX(app_name) app_name, COUNT(*) count, MAX(time) last
                            FROM notes GROUP BY app_id ORDER BY count DESC`).all().map(plain);
  }

  total() { return this.db.prepare('SELECT COUNT(*) c FROM notes').get().c; }

  remove(id, now = Date.now()) {
    const row = this.db.prepare('SELECT key FROM notes WHERE id = ?').get(id);
    if (!row) return;
    this.db.prepare('INSERT OR REPLACE INTO deleted (key, at) VALUES (?, ?)').run(row.key, now);
    this.db.prepare('DELETE FROM notes WHERE id = ?').run(id);
  }
  removeApp(appId, now = Date.now()) {
    this.db.prepare('INSERT OR REPLACE INTO cutoff (app_id, time) VALUES (?, ?)').run(appId, now);
    this.db.prepare('DELETE FROM notes WHERE app_id = ?').run(appId);
  }
  removeAll(now = Date.now()) {
    this.db.prepare("INSERT OR REPLACE INTO cutoff (app_id, time) VALUES ('', ?)").run(now);
    this.db.exec('DELETE FROM notes');
  }

  /** Deletes notifications older than `days` (0 = keep forever). */
  prune(days, now = Date.now()) {
    // Tombstones only matter while Windows might still hold the toast; a week is plenty.
    this.db.prepare('DELETE FROM deleted WHERE at < ?').run(now - 7 * 86400000);
    if (!days) return 0;
    return Number(this.db.prepare('DELETE FROM notes WHERE time < ?').run(now - days * 86400000).changes);
  }

  close() { this.db.close(); }
}

const plain = (r) => ({ ...r });
