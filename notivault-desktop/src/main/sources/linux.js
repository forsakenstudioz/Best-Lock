// Linux: watch the session D-Bus for notifications on their way to the desktop's notification server.
//
// We run `dbus-monitor` (part of the dbus package on every desktop distro) rather than a D-Bus
// library: it uses the bus's BecomeMonitor call, which any app may use on its own session bus, and
// it keeps NotiVault free of native modules.
//
// Two interfaces carry notifications:
//  - org.freedesktop.Notifications.Notify: the standard one (KDE, XFCE, Cinnamon, notify-send, most apps)
//  - org.gtk.Notifications.AddNotification: GNOME's own, used by GApplication and Flatpak apps on GNOME
import { spawn } from 'node:child_process';

const MATCH_RULES = [
  "type='method_call',interface='org.freedesktop.Notifications',member='Notify'",
  "type='method_call',interface='org.gtk.Notifications',member='AddNotification'",
];

const HEADER = /^(method call|method return|signal|error) /;
const TOP_ARG = /^ {3}(string|uint32|int32|array|variant|boolean|byte|double|object path|struct) /;

/** Splits a message's body into its top-level arguments (raw text, one entry each). */
export function splitArgs(lines) {
  const args = [];
  for (const line of lines) {
    if (TOP_ARG.test(line) || !args.length) args.push(line);
    else args[args.length - 1] += '\n' + line; // nested values, or a string that spans lines
  }
  return args;
}

function str(arg) {
  const m = arg && /^ {3}string "([\s\S]*)"\s*$/.exec(arg);
  return m ? m[1] : '';
}

/** Value of `key` in an a{sv} dict as dbus-monitor prints it (strings only). */
function dictString(arg, key) {
  const re = new RegExp(`string "${key}"\\n\\s*variant\\s+string "([\\s\\S]*?)"\\n\\s*\\)`);
  const m = re.exec(arg || '');
  return m ? m[1] : '';
}

/** Turns one dbus-monitor message (header + body lines) into a notification, or null. */
export function parseMessage(header, lines) {
  const member = /member=(\w+)/.exec(header)?.[1];
  const time = Number(/time=([\d.]+)/.exec(header)?.[1]);
  const serial = /serial=(\d+)/.exec(header)?.[1] || '0';
  const sender = /sender=(\S+)/.exec(header)?.[1] || '';
  const args = splitArgs(lines);
  let appId, title, body;

  if (member === 'Notify' && /interface=org\.freedesktop\.Notifications/.test(header)) {
    // Notify(app_name, replaces_id, app_icon, summary, body, actions, hints, expire_timeout)
    const hintsApp = dictString(args[6], 'desktop-entry');
    appId = str(args[0]) || hintsApp || 'unknown';
    title = str(args[3]);
    body = stripMarkup(str(args[4]));
  } else if (member === 'AddNotification' && /interface=org\.gtk\.Notifications/.test(header)) {
    // AddNotification(app_id, notification_id, {title, body, ...})
    appId = str(args[0]) || 'unknown';
    title = dictString(args[2], 'title');
    body = dictString(args[2], 'body');
  } else {
    return null;
  }
  if (!title && !body) return null;
  return {
    key: `lnx:${time || Date.now() / 1000}:${sender}:${serial}`,
    appId,
    appName: prettyAppName(appId),
    title: title || body,
    body: title ? body : '',
    time: Number.isFinite(time) && time > 0 ? Math.round(time * 1000) : Date.now(),
  };
}

// Notify bodies may carry a small subset of HTML (<b>, <i>, <a>, <img>) that the server renders.
export function stripMarkup(s) {
  return s.replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, '')
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');
}

export function prettyAppName(id) {
  if (id === 'unknown') return 'Unknown app';
  let s = id.replace(/\.desktop$/, '');
  // Reverse-domain ids: org.gnome.Nautilus → Nautilus, org.telegram.desktop → Telegram
  if (/^(org|com|io|net|dev|app|de|im|me|ch|fr|uk|us|tv)\.[\w.-]+$/i.test(s)) s = s.split('.').pop();
  s = s.replace(/[-_]/g, ' ');
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/** Feeds dbus-monitor's output in chunks; calls onMessage(header, bodyLines) for each message. */
export class MonitorParser {
  constructor(onMessage) { this.onMessage = onMessage; this.buf = ''; this.header = null; this.lines = []; }
  push(chunk) {
    this.buf += chunk;
    const parts = this.buf.split('\n');
    this.buf = parts.pop();
    for (const line of parts) this.line(line.replace(/\r$/, ''));
  }
  line(line) {
    if (HEADER.test(line)) { this.flush(); this.header = line; this.lines = []; }
    else if (this.header) this.lines.push(line);
  }
  flush() {
    if (this.header) this.onMessage(this.header, this.lines);
    this.header = null; this.lines = [];
  }
}

export class LinuxSource {
  constructor({ onNotification, onStatus }) {
    this.onNotification = onNotification;
    this.onStatus = onStatus;
    this.child = null;
    this.stopped = false;
    this.restarts = 0;
    this.idleFlush = null;
  }

  start() {
    this.stopped = false;
    const parser = new MonitorParser((h, lines) => {
      const n = parseMessage(h, lines);
      if (n) Promise.resolve(this.onNotification(n)).catch((e) => console.warn('NotiVault:', e));
    });
    let child;
    try {
      child = spawn('dbus-monitor', ['--session', ...MATCH_RULES], { stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (e) {
      return this.fail(e);
    }
    this.child = child;
    let errText = '';
    child.on('error', (e) => this.fail(e));
    child.stderr.setEncoding('utf8').on('data', (d) => { errText += d; });
    child.stdout.setEncoding('utf8').on('data', (d) => {
      this.restarts = 0;
      parser.push(d);
      // dbus-monitor only ends a message when the next one starts; flush after a quiet moment.
      clearTimeout(this.idleFlush);
      this.idleFlush = setTimeout(() => parser.flush(), 300);
    });
    child.on('spawn', () => this.onStatus({ ok: true, text: 'Saving desktop notifications' }));
    child.on('exit', (code) => {
      parser.flush();
      if (this.stopped || this.child !== child) return;
      this.child = null;
      this.onStatus({ ok: false, text: `Lost the connection to the desktop (${(errText.trim().split('\n').pop() || 'exit ' + code)}). Reconnecting…` });
      const wait = Math.min(60000, 2000 * 2 ** this.restarts++);
      this.retry = setTimeout(() => this.start(), wait);
    });
  }

  fail(e) {
    if (e && e.code === 'ENOENT') {
      this.onStatus({ ok: false, text: "dbus-monitor isn't installed. Install the \"dbus\" package (on Debian/Ubuntu: dbus-bin), then restart NotiVault." });
    } else {
      this.onStatus({ ok: false, text: "Can't watch notifications: " + (e?.message || e) });
    }
  }

  stop() {
    this.stopped = true;
    clearTimeout(this.retry);
    clearTimeout(this.idleFlush);
    if (this.child) { this.child.kill(); this.child = null; }
  }
}
