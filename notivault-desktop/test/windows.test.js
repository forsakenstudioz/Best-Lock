import test from 'node:test';
import assert from 'node:assert/strict';
import { parseToast, nameFromAumid, filetimeToMs } from '../src/main/sources/windows.js';

test('parses toast text, skips attribution, decodes entities', () => {
  const xml = `<toast launch="x"><visual><binding template="ToastGeneric">
    <text hint-maxLines="1">Priya &amp; Arun</text><text>See you at 5 &lt;3</text><text>Bring the &quot;keys&quot; &#128273;</text>
    <text placement="attribution">via Microsoft Edge</text></binding></visual></toast>`;
  assert.deepEqual(parseToast(xml), { title: 'Priya & Arun', body: 'See you at 5 <3\nBring the "keys" 🔑' });
});

test('toast with no text is skipped', () => {
  assert.equal(parseToast('<toast><visual><binding template="ToastGeneric"><text/></binding></visual></toast>'), null);
});

test('readable names from app ids', () => {
  assert.equal(nameFromAumid('Microsoft.WindowsTerminal_8wekyb3d8bbwe!App'), 'Windows Terminal');
  assert.equal(nameFromAumid('{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\\WindowsPowerShell\\v1.0\\powershell.exe'), 'powershell');
  assert.equal(nameFromAumid('E046963F.LenovoCompanion_k1h2ywk1493x8!App'), 'Lenovo Companion');
  assert.equal(nameFromAumid('Discord'), 'Discord');
});

test('FILETIME to ms', () => {
  assert.equal(filetimeToMs('116444736000000000'), 0);
  assert.equal(new Date(filetimeToMs('134423435300939654')).getUTCFullYear(), 2026);
});
