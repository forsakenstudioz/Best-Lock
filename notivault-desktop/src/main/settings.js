import fs from 'node:fs';
import crypto from 'node:crypto';

export const KEEP_DAYS = [7, 30, 90, 365, 0]; // 0 = forever, same choices as the phone app

const DEFAULTS = {
  keepDays: 30,
  excluded: [],        // app ids that are never saved
  paused: false,
  startAtLogin: true,
  pin: null,           // { salt, hash } (scrypt) when the lock is on
};

export class Settings {
  constructor(file) {
    this.file = file;
    let saved = {};
    try { saved = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { /* first run */ }
    this.data = { ...DEFAULTS, ...saved };
  }
  get(k) { return this.data[k]; }
  set(k, v) { this.data[k] = v; this.save(); }
  save() {
    const tmp = this.file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2));
    fs.renameSync(tmp, this.file);
  }
  /** What the window may see: never the PIN hash. */
  public() {
    const { pin, ...rest } = this.data;
    return { ...rest, hasPin: !!pin };
  }

  setPin(pin) {
    if (!pin) { this.set('pin', null); return; }
    const salt = crypto.randomBytes(16).toString('hex');
    this.set('pin', { salt, hash: crypto.scryptSync(pin, salt, 32).toString('hex') });
  }
  checkPin(pin) {
    const p = this.data.pin;
    if (!p) return true;
    const got = crypto.scryptSync(String(pin), p.salt, 32);
    return crypto.timingSafeEqual(got, Buffer.from(p.hash, 'hex'));
  }
}
