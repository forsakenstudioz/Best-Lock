// Live check for the Linux listener, run in CI under a real session bus with a real
// notification daemon (dunst): send notifications with notify-send and gdbus, and make sure
// LinuxSource hears them. Usage: dbus-run-session -- node scripts/linux-live-check.mjs
import { execFileSync } from 'node:child_process';
import { LinuxSource } from '../src/main/sources/linux.js';

const got = [];
const src = new LinuxSource({ onNotification: (n) => got.push(n), onStatus: (s) => console.log('status:', s.text) });
src.start();
await new Promise((r) => setTimeout(r, 1500));

execFileSync('notify-send', ['-a', 'Live Test', 'Hello from CI', 'Line one\nLine "two" & <b>bold</b>']);
// GNOME's interface: nobody owns org.gtk.Notifications here, so the call fails, but it still
// crosses the bus and the monitor sees it, which is all we need to test the parser.
try {
  execFileSync('gdbus', ['call', '--session', '--dest', 'org.gtk.Notifications', '--object-path', '/org/gtk/Notifications',
    '--method', 'org.gtk.Notifications.AddNotification', 'org.example.Demo', 'n1',
    "{'title': <'GTK title'>, 'body': <'GTK body'>}"], { stdio: 'ignore', timeout: 5000 });
} catch { /* expected: no GTK notification server */ }
await new Promise((r) => setTimeout(r, 1500));
src.stop();

console.log(JSON.stringify(got, null, 2));
const fd = got.find((n) => n.appId === 'Live Test');
const gtk = got.find((n) => n.appId === 'org.example.Demo');
const fail = (m) => { console.error('FAIL:', m); process.exit(1); };
if (!fd) fail('notify-send notification not seen');
if (fd.title !== 'Hello from CI' || fd.body !== 'Line one\nLine "two" & bold') fail('notify-send text wrong: ' + JSON.stringify(fd));
if (!gtk) fail('org.gtk.Notifications call not seen');
if (gtk.title !== 'GTK title' || gtk.body !== 'GTK body') fail('GTK text wrong: ' + JSON.stringify(gtk));
console.log('Linux live check passed');
process.exit(0);
