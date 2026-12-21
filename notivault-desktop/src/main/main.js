import { app, BrowserWindow, Tray, Menu, ipcMain, clipboard, nativeImage, shell, dialog } from 'electron';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Vault } from './store.js';
import { Settings, KEEP_DAYS } from './settings.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.join(here, '..', '..');
const ICON = path.join(ROOT, 'build', 'icon.png');
const startHidden = process.argv.includes('--hidden');

// For development: keep a test vault apart from the real one.
if (process.env.NOTIVAULT_DATA) app.setPath('userData', process.env.NOTIVAULT_DATA);
if (!app.requestSingleInstanceLock()) app.exit(0);
if (process.platform === 'win32') app.setAppUserModelId('dev.bestlock.notivault.desktop');

let win = null, tray = null, vault, settings, source;
let quitting = false;
let unlocked = false;
let status = { ok: false, text: 'Starting…' };

app.on('second-instance', () => showWindow());

app.whenReady().then(async () => {
  const dir = app.getPath('userData');
  fs.mkdirSync(dir, { recursive: true });
  vault = new Vault(path.join(dir, 'vault.db'));
  settings = new Settings(path.join(dir, 'settings.json'));
  unlocked = !settings.get('pin');

  vault.prune(settings.get('keepDays'));
  setInterval(() => vault.prune(settings.get('keepDays')), 3600000);

  applyStartAtLogin();
  registerIpc();
  createTray();
  if (!startHidden) showWindow();
  await startSource();
});

// Closing the window keeps NotiVault saving in the background; quit from the tray.
app.on('window-all-closed', () => {});
app.on('before-quit', () => { quitting = true; source?.stop(); });

async function startSource() {
  const handlers = { onNotification: save, onStatus: setStatus };
  if (process.platform === 'win32') {
    const { WindowsSource } = await import('./sources/windows.js');
    source = new WindowsSource(handlers);
  } else if (process.platform === 'linux') {
    const { LinuxSource } = await import('./sources/linux.js');
    source = new LinuxSource(handlers);
  } else {
    setStatus({ ok: false, text: 'NotiVault for PC runs on Windows and Linux.' });
    return;
  }
  await source.start();
}

function save(n) {
  if (settings.get('paused') || settings.get('excluded').includes(n.appId)) return;
  const keep = settings.get('keepDays');
  if (keep && n.time < Date.now() - keep * 86400000) return; // older than "Keep for": would be pruned anyway
  const row = vault.add(n);
  if (row) {
    send('vault:new', row);
    updateTray();
  }
}

function setStatus(s) {
  status = s;
  send('vault:status', s);
  updateTray();
}

function send(ch, data) {
  if (win && !win.isDestroyed() && unlocked) win.webContents.send(ch, data);
}

function showWindow() {
  if (!app.isReady()) return;
  if (win && !win.isDestroyed()) {
    if (win.isMinimized()) win.restore();
    win.show(); win.focus();
    return;
  }
  win = new BrowserWindow({
    width: 1100, height: 720, minWidth: 720, minHeight: 480,
    title: 'NotiVault',
    icon: ICON,
    backgroundColor: '#00000000',
    autoHideMenuBar: true,
    show: false,
    webPreferences: {
      preload: path.join(here, '..', 'preload.cjs'),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
    },
  });
  win.removeMenu();
  win.loadFile(path.join(here, '..', 'renderer', 'index.html'));
  win.once('ready-to-show', () => win.show());
  win.on('close', (e) => {
    if (!quitting) { e.preventDefault(); win.hide(); }
  });
  // With a PIN set, the vault locks again whenever the window is put away.
  win.on('hide', () => { if (settings.get('pin')) { unlocked = false; win.webContents.send('vault:locked'); } });
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.webContents.on('will-navigate', (e) => e.preventDefault());
}

function createTray() {
  let img = nativeImage.createFromPath(ICON);
  if (!img.isEmpty()) img = img.resize({ width: process.platform === 'win32' ? 16 : 22 });
  tray = new Tray(img);
  tray.on('click', () => showWindow());
  updateTray();
}

function updateTray() {
  if (!tray) return;
  const paused = settings.get('paused');
  tray.setToolTip(`NotiVault: ${vault.total()} saved${paused ? ' (paused)' : status.ok ? '' : ' (not saving)'}`);
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open NotiVault', click: showWindow },
    { label: paused ? 'Resume saving' : 'Pause saving', click: () => { settings.set('paused', !paused); pushSettings(); updateTray(); } },
    { type: 'separator' },
    { label: 'Quit', click: () => app.quit() },
  ]));
}

function pushSettings() { if (win && !win.isDestroyed()) win.webContents.send('vault:settings', settings.public()); }

function applyStartAtLogin() {
  const on = settings.get('startAtLogin');
  if (process.platform === 'win32') {
    // The portable build runs from a temp folder; start the .exe the user actually has instead.
    const exe = process.env.PORTABLE_EXECUTABLE_FILE || process.execPath;
    const args = app.isPackaged ? ['--hidden'] : [app.getAppPath(), '--hidden'];
    app.setLoginItemSettings({ openAtLogin: on && (app.isPackaged || process.env.NOTIVAULT_DEV_AUTOSTART === '1'), path: exe, args });
  } else if (process.platform === 'linux') {
    const file = path.join(process.env.XDG_CONFIG_HOME || path.join(os.homedir(), '.config'), 'autostart', 'notivault.desktop');
    try {
      if (on && app.isPackaged) {
        const exe = process.env.APPIMAGE || process.execPath; // an AppImage's execPath is inside a temp mount
        fs.mkdirSync(path.dirname(file), { recursive: true });
        fs.writeFileSync(file, [
          '[Desktop Entry]', 'Type=Application', 'Name=NotiVault', 'Comment=Saves your notifications',
          `Exec="${exe}" --hidden`, 'X-GNOME-Autostart-enabled=true', 'NoDisplay=true', '',
        ].join('\n'));
      } else if (!on) {
        fs.rmSync(file, { force: true });
      }
    } catch (e) { console.warn('NotiVault: autostart:', e.message); }
  }
}

function registerIpc() {
  const guard = (fn) => (e, ...a) => {
    if (!unlocked) throw new Error('locked');
    return fn(...a);
  };
  ipcMain.handle('vault:state', () => ({
    locked: !unlocked, status, platform: process.platform, version: app.getVersion(), keepChoices: KEEP_DAYS,
  }));
  ipcMain.handle('vault:unlock', (e, pin) => {
    if (unlocked) return true;
    if (!settings.checkPin(pin)) return false;
    unlocked = true;
    return true;
  });
  ipcMain.handle('vault:list', guard((q) => vault.list(q || {})));
  ipcMain.handle('vault:apps', guard(() => vault.apps()));
  ipcMain.handle('vault:delete', guard((id) => { vault.remove(id); updateTray(); }));
  ipcMain.handle('vault:copy', guard((text) => clipboard.writeText(String(text))));
  ipcMain.handle('vault:settings', guard(() => settings.public()));
  ipcMain.handle('vault:set', guard((k, v) => {
    if (k === 'keepDays' && KEEP_DAYS.includes(v)) { settings.set(k, v); vault.prune(v); }
    else if (k === 'paused') settings.set(k, !!v);
    else if (k === 'startAtLogin') { settings.set(k, !!v); applyStartAtLogin(); }
    else throw new Error('unknown setting ' + k);
    updateTray();
    return settings.public();
  }));
  ipcMain.handle('vault:exclude', guard((appId, on, alsoDelete) => {
    const set = new Set(settings.get('excluded'));
    if (on) set.add(appId); else set.delete(appId);
    settings.set('excluded', [...set]);
    if (on && alsoDelete) vault.removeApp(appId);
    updateTray();
    return settings.public();
  }));
  ipcMain.handle('vault:setPin', guard((pin) => {
    if (pin && !/^\d{4,12}$/.test(pin)) throw new Error('PIN must be 4–12 digits');
    settings.setPin(pin || null);
    return settings.public();
  }));
  ipcMain.handle('vault:deleteAll', guard(async () => {
    const r = await dialog.showMessageBox(win, {
      type: 'warning', buttons: ['Cancel', 'Delete everything'], defaultId: 0, cancelId: 0,
      title: 'Delete all', message: 'Delete every saved notification?', detail: "This can't be undone.",
    });
    if (r.response !== 1) return false;
    vault.removeAll();
    updateTray();
    return true;
  }));
  ipcMain.handle('vault:openDataFolder', guard(() => shell.openPath(app.getPath('userData'))));
}
