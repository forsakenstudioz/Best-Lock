import test from 'node:test';
import assert from 'node:assert/strict';
import { MonitorParser, parseMessage, prettyAppName, stripMarkup } from '../src/main/sources/linux.js';

// Captured in the format dbus-monitor prints (dbus 1.14).
const SAMPLE = `signal time=1766300000.000001 sender=org.freedesktop.DBus -> destination=:1.99 serial=2 path=/org/freedesktop/DBus; interface=org.freedesktop.DBus; member=NameAcquired
   string ":1.99"
method call time=1766300012.345678 sender=:1.88 -> destination=:1.30 serial=7 path=/org/freedesktop/Notifications; interface=org.freedesktop.Notifications; member=Notify
   string "Thunderbird"
   uint32 0
   string "thunderbird"
   string "New mail from Priya"
   string "Trip plans
<b>Saturday</b> works &amp; I'll book"
   array [
      string "default"
      string "Open"
   ]
   array [
      dict entry(
         string "desktop-entry"
         variant             string "org.mozilla.Thunderbird"
      )
      dict entry(
         string "urgency"
         variant             byte 1
      )
   ]
   int32 -1
method call time=1766300020.5 sender=:1.40 -> destination=org.gtk.Notifications serial=31 path=/org/gtk/Notifications; interface=org.gtk.Notifications; member=AddNotification
   string "org.gnome.Nautilus"
   string "transfer"
   array [
      dict entry(
         string "title"
         variant             string "Copy finished"
      )
      dict entry(
         string "body"
         variant             string "3 files copied
to Documents"
      )
      dict entry(
         string "priority"
         variant             string "normal"
      )
   ]
method call time=1766300030.1 sender=:1.41 -> destination=:1.30 serial=9 path=/org/freedesktop/Notifications; interface=org.freedesktop.Notifications; member=Notify
   string ""
   uint32 0
   string ""
   string ""
   string ""
   array [
   ]
   array [
   ]
   int32 -1
`;

function parseAll(text, chunk = 17) {
  const out = [];
  const p = new MonitorParser((h, l) => { const n = parseMessage(h, l); if (n) out.push(n); });
  for (let i = 0; i < text.length; i += chunk) p.push(text.slice(i, i + chunk)); // split mid-line on purpose
  p.flush();
  return out;
}

test('parses freedesktop Notify and GTK AddNotification, skips the rest', () => {
  const got = parseAll(SAMPLE);
  assert.equal(got.length, 2);
  assert.deepEqual(got[0], {
    key: 'lnx:1766300012.345678::1.88:7', appId: 'Thunderbird', appName: 'Thunderbird',
    title: 'New mail from Priya', body: "Trip plans\nSaturday works & I'll book", time: 1766300012346,
  });
  assert.equal(got[1].appId, 'org.gnome.Nautilus');
  assert.equal(got[1].appName, 'Nautilus');
  assert.equal(got[1].title, 'Copy finished');
  assert.equal(got[1].body, '3 files copied\nto Documents');
});

test('CRLF and one-chunk input', () => {
  assert.equal(parseAll(SAMPLE.replace(/\n/g, '\r\n'), 1e9).length, 2);
});

test('app names and markup', () => {
  assert.equal(prettyAppName('notify-send'), 'Notify send');
  assert.equal(prettyAppName('org.telegram.desktop'), 'Telegram');
  assert.equal(prettyAppName('firefox.desktop'), 'Firefox');
  assert.equal(stripMarkup('a<br/>b <a href="x">link</a>'), 'a\nb link');
});
