// Windows: read the notification database Windows itself keeps for the signed-in user.
//
// Why not the UserNotificationListener API? It only works for apps with package identity (MSIX),
// and asks the user for access. Windows already writes every toast to wpndatabase.db (SQLite) the
// moment it is shown, and the user can read their own copy, so we poll that instead.
//
// A toast leaves the database once it's dismissed from Notification Center, so we poll often and
// keep our own copy. We copy the db + WAL to a temp folder before opening it: opening the live file
// would need write access to its -shm file and could get in the way of Windows' own writer.
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';

const DB_DIR = path.join(process.env.LOCALAPPDATA || '', 'Microsoft', 'Windows', 'Notifications');
const DB_NAME = 'wpndatabase.db';
const FILETIME_EPOCH = 116444736000000000n; // 1601-01-01 to 1970-01-01, in 100 ns ticks

export function filetimeToMs(ft) {
  return Number((BigInt(ft) - FILETIME_EPOCH) / 10000n);
}

const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
export function decodeXml(s) {
  return s.replace(/&(#x[0-9a-f]+|#\d+|\w+);/gi, (m, e) => {
    if (e[0] === '#') {
      const code = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
      return Number.isFinite(code) ? String.fromCodePoint(code) : m;
    }
    return ENTITIES[e.toLowerCase()] ?? m;
  });
}

/** Pulls title and body out of a toast's XML. Returns null if it has no text at all. */
export function parseToast(xml) {
  const texts = [];
  for (const m of xml.matchAll(/<text\b([^>]*?)(?:\/>|>([\s\S]*?)<\/text>)/g)) {
    const attrs = m[1] || '';
    const t = decodeXml((m[2] || '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')).trim();
    // Attribution text ("via Microsoft Edge", a site name) is not part of the message.
    if (!t || /placement\s*=\s*["']attribution/.test(attrs)) continue;
    texts.push(t);
  }
  if (!texts.length) return null;
  return { title: texts[0], body: texts.slice(1).join('\n') };
}

/** A readable fallback name from an AppUserModelID, used when Start menu has no entry for it. */
export function nameFromAumid(aumid) {
  let s = aumid;
  if (s.includes('\\')) s = s.split('\\').pop().replace(/\.exe$/i, '');       // {GUID}\Folder\app.exe
  else if (s.includes('!')) s = s.split('!')[0].replace(/_[a-z0-9]{13}$/i, ''); // Pkg.Name_hash!App
  s = s.split('.').filter((p) => !/^[0-9A-F]{6,}$/i.test(p)).pop() || s;
  return s.replace(/([a-z])([A-Z])/g, '$1 $2');
}

// App names come from the Start menu (Get-StartApps), which maps AppUserModelIDs to display names.
class AppNames {
  constructor() { this.map = new Map(); this.loadedAt = 0; this.loading = null; }
  async refresh() {
    if (this.loading) return this.loading;
    this.loading = new Promise((resolve) => {
      execFile('powershell.exe',
        ['-NoProfile', '-NonInteractive', '-Command',
          '[Console]::OutputEncoding=[Text.Encoding]::UTF8; Get-StartApps | Select-Object Name,AppID | ConvertTo-Json -Compress'],
        { windowsHide: true, maxBuffer: 8 * 1024 * 1024, timeout: 30000 },
        (err, out) => {
          if (!err) {
            try {
              for (const a of [].concat(JSON.parse(out) || [])) if (a.AppID && a.Name) this.map.set(a.AppID.toLowerCase(), a.Name);
            } catch { /* keep what we had */ }
          }
          this.loadedAt = Date.now();
          this.loading = null;
          resolve();
        });
    });
    return this.loading;
  }
  async name(aumid) {
    const key = aumid.toLowerCase();
    if (!this.map.has(key) && Date.now() - this.loadedAt > 10 * 60000) await this.refresh();
    return this.map.get(key) || nameFromAumid(aumid);
  }
}

export class WindowsSource {
  constructor({ onNotification, onStatus, intervalMs = 1000 }) {
    this.onNotification = onNotification;
    this.onStatus = onStatus;
    this.intervalMs = intervalMs;
    this.names = new AppNames();
    this.tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'notivault-'));
    this.lastStamp = '';
    this.timer = null;
    this.busy = false;
  }

  async start() {
    if (!fs.existsSync(path.join(DB_DIR, DB_NAME))) {
      this.onStatus({ ok: false, text: "Can't find Windows' notification list on this PC." });
      return;
    }
    await this.names.refresh();
    this.onStatus({ ok: true, text: 'Saving Windows notifications' });
    const tick = async () => {
      if (!this.busy) { this.busy = true; try { await this.poll(); } finally { this.busy = false; } }
    };
    this.timer = setInterval(tick, this.intervalMs);
    tick();
  }

  stop() {
    clearInterval(this.timer);
    try { fs.rmSync(this.tmp, { recursive: true, force: true }); } catch { /* temp folder */ }
  }

  stamp() {
    // Only copy when the db or its WAL changed: polling every second must stay cheap.
    return ['', '-wal'].map((s) => {
      try { const st = fs.statSync(path.join(DB_DIR, DB_NAME + s)); return st.mtimeMs + ':' + st.size; } catch { return '-'; }
    }).join('|');
  }

  async poll() {
    const stamp = this.stamp();
    if (stamp === this.lastStamp) return;
    let rows;
    try {
      for (const s of ['', '-wal']) {
        const from = path.join(DB_DIR, DB_NAME + s), to = path.join(this.tmp, DB_NAME + s);
        if (fs.existsSync(from)) fs.copyFileSync(from, to); else fs.rmSync(to, { force: true });
      }
      fs.rmSync(path.join(this.tmp, DB_NAME + '-shm'), { force: true });
      const db = new DatabaseSync(path.join(this.tmp, DB_NAME), { readOnly: false });
      try {
        rows = db.prepare(`SELECT n.Id id, CAST(n.ArrivalTime AS TEXT) arrival, CAST(n.Payload AS TEXT) payload,
                                  h.PrimaryId aumid
                           FROM Notification n JOIN NotificationHandler h ON h.RecordId = n.HandlerId
                           WHERE n.Type = 'toast' ORDER BY n.ArrivalTime`).all();
      } finally { db.close(); }
      this.lastStamp = stamp;
      if (this.failed) { this.failed = false; this.onStatus({ ok: true, text: 'Saving Windows notifications' }); }
    } catch (e) {
      // Usually a copy caught Windows mid-write; the next poll tries again.
      if (!this.failed) console.warn('NotiVault: reading notification list failed:', e.message);
      this.failedCount = (this.failedCount || 0) + 1;
      if (this.failedCount > 30 && !this.failed) {
        this.failed = true;
        this.onStatus({ ok: false, text: "Can't read Windows' notification list right now. Retrying…" });
      }
      return;
    }
    this.failedCount = 0;

    for (const r of rows) {
      const parsed = r.payload && parseToast(r.payload);
      if (!parsed) continue;
      // Windows reuses a row when an app updates a toast, so the text is part of the key:
      // an edited message is kept as a new entry, like the phone app does.
      const key = `win:${r.aumid}:${r.arrival}:${hash(parsed.title + '\u0000' + parsed.body)}`;
      await this.onNotification({
        key,
        appId: r.aumid,
        appName: await this.names.name(r.aumid),
        title: parsed.title,
        body: parsed.body,
        time: filetimeToMs(r.arrival),
      });
    }
  }
}

function hash(s) {
  let h = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 0x01000193);
  return (h >>> 0).toString(36);
}
